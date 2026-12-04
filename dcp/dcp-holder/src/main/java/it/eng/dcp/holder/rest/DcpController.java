package it.eng.dcp.holder.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.eng.dcp.common.model.CredentialMessage;
import it.eng.dcp.common.model.CredentialOfferMessage;
import it.eng.dcp.common.model.PresentationQueryMessage;
import it.eng.dcp.common.model.PresentationResponseMessage;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.RequestParticipantContext;
import it.eng.dcp.holder.exception.CredentialOfferForbiddenException;
import it.eng.dcp.holder.service.HolderService;
import it.eng.dcp.holder.service.PresentationQueryAuthorization;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * DCP REST controller implementing presentation query endpoint and reception endpoints for credentials/offers.
 * Delegates business logic to HolderService.
 */
@RestController
@RequestMapping(path = "/${dcp.base-path.dcp:dcp}", produces =  MediaType.APPLICATION_JSON_VALUE)
@Slf4j
public class DcpController {

    static final String PRESENTATION_DEFINITION_NOT_SUPPORTED =
            "presentationDefinition is not supported; use scope";

    private static final ObjectMapper OFFER_MAPPER = new ObjectMapper();

    private final HolderService holderService;
    private final RequestParticipantContext requestParticipantContext;

    @Autowired
    public DcpController(HolderService holderService, RequestParticipantContext requestParticipantContext) {
        this.holderService = holderService;
        this.requestParticipantContext = requestParticipantContext;
    }

    /**
     * Presentation query endpoint.
     * Accepts presentation queries from verifiers and returns verifiable presentations.
     *
     * <p>Per DCP v1.0.1 §5.3.1 the bearer token is the Verifier's Self-Issued ID Token, addressed to this
     * participant, carrying in its {@code token} claim an access token that this participant issued to that
     * Verifier. A missing or invalid token of either kind, including a missing access token, gets 401.
     * Requested scopes the access token does not authorize are dropped (fewer presentations, still 200).
     *
     * <p>A query carrying {@code presentationDefinition} (and no {@code scope}) is not supported and gets 501
     * after authentication and structural validation. A query carrying both {@code scope} and
     * {@code presentationDefinition}, or neither, gets 400.
     *
     * @param authorization HTTP Authorization header with Bearer token
     * @param query The presentation query message
     * @param request The inbound request, which addresses the participant
     * @return PresentationResponseMessage or error response (400, 401, 429, 500, 501)
     */
    @PostMapping(path = "/presentations/query")
    public ResponseEntity<?> queryPresentations(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                @RequestBody PresentationQueryMessage query,
                                                HttpServletRequest request) {
        // Unknown or disabled participant gets 404 before any token validation
        ParticipantContext participant = requestParticipantContext.require(request);
        log.info("Received presentation query request");
        log.debug("Query details: scope={}, presentationDefinition present={}",
                query != null ? query.getScope() : null,
                query != null && query.getPresentationDefinition() != null);

        // Check for Authorization header
        if (authorization == null || authorization.trim().isEmpty()) {
            log.error("Missing Authorization header");
            return ResponseEntity.status(401).build();
        }

        // Extract bearer token
        if (!authorization.startsWith("Bearer ")) {
            log.error("Invalid Authorization header format");
            return ResponseEntity.status(401).build();
        }
        String token = authorization.substring("Bearer ".length());

        try {
            // Validate the Verifier's Self-Issued ID Token, then the access token it carries
            PresentationQueryAuthorization queryAuthorization = holderService.authorizePresentationQuery(token, participant);
            String verifierDid = queryAuthorization.verifierDid();
            log.info("Presentation query from verifier: {}", verifierDid);

            // Validate presentation query message structure
            String validationError = validatePresentationQuery(query);
            if (validationError != null) {
                log.error("Presentation query validation failed: {}", validationError);
                return ResponseEntity.status(400).body(validationError);
            }

            // Presentation definitions are optional in DCP v1.0.1 (section 5.4.1.1) and are not supported
            if (query.getPresentationDefinition() != null) {
                log.warn("Presentation query with presentationDefinition rejected: not supported");
                return ResponseEntity.status(501).body(PRESENTATION_DEFINITION_NOT_SUPPORTED);
            }

            // Rate limiting per querying Verifier DID
            if (!holderService.checkRateLimit(verifierDid)) {
                log.warn("Presentation query rate limit exceeded for verifier: {}", verifierDid);
                return ResponseEntity.status(429).build();
            }

            // Create presentation
            PresentationResponseMessage resp = holderService.createPresentation(query, queryAuthorization, participant);
            return ResponseEntity.ok(resp);
        } catch (SecurityException se) {
            log.error("Security exception during presentation query - invalid token: {}", se.getMessage());
            return ResponseEntity.status(401).build();
        } catch (Exception e) {
            log.error("Error processing presentation query: {}", e.getMessage(), e);
            return ResponseEntity.status(500).body(e.getMessage());
        }
    }

    /**
     * Validates the presentation query message structure according to DCP spec.
     *
     * @param query The presentation query message to validate
     * @return Error message if validation fails, null if valid
     */
    private String validatePresentationQuery(PresentationQueryMessage query) {
        if (query == null) {
            return "Presentation query message is required";
        }

        // Validate @context is present (required per DCP spec)
        if (query.getContext() == null || query.getContext().isEmpty()) {
            return "Missing required @context field";
        }

        // Validate type is present (required per DCP spec)
        if (query.getType() == null || query.getType().isBlank()) {
            return "Missing required type field";
        }

        // Validate that either scope OR presentationDefinition is provided, but not both
        boolean hasScope = query.getScope() != null && !query.getScope().isEmpty();
        boolean hasPresentationDefinition = query.getPresentationDefinition() != null;

        if (hasScope && hasPresentationDefinition) {
            return "Cannot specify both scope and presentationDefinition";
        }

        if (!hasScope && !hasPresentationDefinition) {
            return "Must specify either scope or presentationDefinition";
        }

        return null; // Valid
    }

    /**
     * Credential reception endpoint.
     * Receives credentials or rejection messages from issuers.
     *
     * @param authorization HTTP Authorization header with Bearer token from issuer
     * @param msg The credential message
     * @param request The inbound request, which addresses the participant
     * @return Success response with saved/skipped counts or error response
     */
    @PostMapping(path = "/credentials")
    public ResponseEntity<?> receiveCredentials(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                @RequestBody CredentialMessage msg,
                                                HttpServletRequest request) {
        ParticipantContext participant = requestParticipantContext.require(request);
        log.info("Received credential message - status: {}, issuerPid: {}, holderPid: {}",
                msg != null ? msg.getStatus() : "null",
                msg != null ? msg.getIssuerPid() : "null",
                msg != null ? msg.getHolderPid() : "null");

        // Check for Authorization header
        if (authorization == null || authorization.trim().isEmpty()) {
            log.error("Missing Authorization header");
            return ResponseEntity.status(401).body("Missing Authorization header");
        }

        // Extract bearer token
        if (!authorization.startsWith("Bearer ")) {
            log.error("Invalid Authorization header format");
            return ResponseEntity.status(401).body("Invalid Authorization header format");
        }
        String token = authorization.substring("Bearer ".length());

        try {
            // Authorize issuer
            String issuerDid = holderService.authorizeIssuer(token, participant);

            // Validate message
            if (msg == null || msg.getStatus() == null) {
                log.error("Invalid credential message: message or status is null");
                return ResponseEntity.badRequest().body("Missing credential message or status");
            }

            String status = msg.getStatus();

            if ("ISSUED".equalsIgnoreCase(status)) {
                // Process issued credentials
                HolderService.CredentialReceptionResult result = holderService.processIssuedCredentials(msg, issuerDid, participant);

                if (result.isEmpty()) {
                    log.error("No credentials were saved. All {} credentials were skipped due to validation errors. Check logs for details.",
                            result.getSkippedCount());
                    return ResponseEntity.status(400).body(Map.of(
                            "saved", 0,
                            "skipped", result.getSkippedCount(),
                            "error", "All credentials had empty or invalid payloads. Per DCP spec 6.5.2, payload must contain a Verifiable Credential."
                    ));
                }

                if (result.hasSkipped()) {
                    log.warn("Partial success: saved {} credentials, skipped {} credentials",
                            result.getSavedCount(), result.getSkippedCount());
                    return ResponseEntity.ok(Map.of(
                            "saved", result.getSavedCount(),
                            "skipped", result.getSkippedCount()
                    ));
                }

                log.info("Successfully saved all {} credentials", result.getSavedCount());
                return ResponseEntity.ok(Map.of("saved", result.getSavedCount()));

            } else if ("REJECTED".equalsIgnoreCase(status)) {
                // Process rejection
                holderService.processRejectedCredentials(msg, participant);
                log.info("Returning rejected status response");
                return ResponseEntity.ok(Map.of("status", "rejected"));

            } else {
                log.error("Unknown credential message status received: {}", status);
                return ResponseEntity.badRequest().body("Unknown status");
            }

        } catch (SecurityException se) {
            log.error("Security exception during credential reception - invalid token: {}", se.getMessage());
            return ResponseEntity.status(401).body("Invalid token");
        } catch (IllegalArgumentException e) {
            log.error("Invalid credential message: {}", e.getMessage());
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            log.error("Error processing credential message: {}", e.getMessage(), e);
            return ResponseEntity.status(500).body("Internal error: " + e.getMessage());
        }
    }

    /**
     * Credential offer reception endpoint (DCP v1.0.1 §6.6).
     * Receives credential offers from issuers.
     *
     * <p>The issuer authenticates with a Self-Issued ID Token addressed to this participant. A missing or invalid
     * token gets 401. A valid token whose {@code sub} is not the offer's {@code issuer}, or whose issuer is not a
     * trusted issuer, gets 403. Sparse offers are resolved from the metadata of the trusted issuer, fetched from
     * the {@code IssuerService} endpoint of its DID document.
     *
     * @param authorization HTTP Authorization header with Bearer token from issuer
     * @param offer The credential offer message
     * @param request The inbound request, which addresses the participant
     * @return Acceptance response, or 400, 401, 403 or 500
     */
    @PostMapping(path = "/offers")
    public ResponseEntity<?> receiveOffer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                          @RequestBody Map<String, Object> offer,
                                          HttpServletRequest request) {
        ParticipantContext participant = requestParticipantContext.require(request);
        log.info("Received credential offer");

        if (authorization == null || authorization.trim().isEmpty()) {
            log.error("Missing Authorization header");
            return ResponseEntity.status(401).body("Missing Authorization header");
        }
        if (!authorization.startsWith("Bearer ")) {
            log.error("Invalid Authorization header format");
            return ResponseEntity.status(401).body("Invalid Authorization header format");
        }
        String token = authorization.substring("Bearer ".length());

        try {
            Object rawIssuer = offer != null ? offer.get("issuer") : null;
            String offerIssuer = rawIssuer instanceof String issuer ? issuer : null;
            holderService.authorizeCredentialOffer(token, offerIssuer, participant);

            CredentialOfferMessage com = OFFER_MAPPER.convertValue(offer, CredentialOfferMessage.class);
            boolean accepted = holderService.processCredentialOffer(com, participant);
            return ResponseEntity.ok(Map.of("accepted", accepted));
        } catch (SecurityException se) {
            log.error("Security exception during credential offer - invalid token: {}", se.getMessage());
            return ResponseEntity.status(401).body("Invalid token");
        } catch (CredentialOfferForbiddenException fe) {
            log.error("Credential offer rejected: {}", fe.getMessage());
            return ResponseEntity.status(403).body(fe.getMessage());
        } catch (IllegalArgumentException e) {
            log.error("Invalid credential offer: {}", e.getMessage());
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            log.error("Error processing credential offer: {}", e.getMessage(), e);
            return ResponseEntity.status(500).body("Internal error: " + e.getMessage());
        }
    }
}
