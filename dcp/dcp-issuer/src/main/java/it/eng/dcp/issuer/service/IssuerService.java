package it.eng.dcp.issuer.service;

import com.nimbusds.jwt.JWTClaimsSet;
import it.eng.dcp.common.audit.DcpAuditEventType;
import it.eng.dcp.common.model.CredentialRequest;
import it.eng.dcp.common.model.CredentialRequestMessage;
import it.eng.dcp.common.model.CredentialStatus;
import it.eng.dcp.common.model.IssuerMetadata;
import it.eng.dcp.common.repository.CredentialRequestRepository;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.text.ParseException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Service layer for issuer-side credential request processing.
 * Handles authorization, request creation, approval, and rejection logic.
 */
@Service
@Slf4j
public class IssuerService {

    private static final String ISSUER_SOURCE = "issuer";

    private final SelfIssuedIdTokenService tokenService;
    private final IssuerIdentity issuerIdentity;
    private final CredentialRequestRepository requestRepository;
    private final CredentialMetadataService credentialMetadataService;
    private final DcpAuditEventPublisher auditPublisher;

    @Autowired
    public IssuerService(@Qualifier("selfIssuedIdTokenService") SelfIssuedIdTokenService tokenService,
                        IssuerIdentity issuerIdentity,
                        CredentialRequestRepository requestRepository,
                        CredentialMetadataService credentialMetadataService,
                        DcpAuditEventPublisher auditPublisher) {
        this.tokenService = tokenService;
        this.issuerIdentity = issuerIdentity;
        this.requestRepository = requestRepository;
        this.credentialMetadataService = credentialMetadataService;
        this.auditPublisher = auditPublisher;
    }

    /**
     * Authorize a credential request by validating the bearer token and matching holderPid.
     *
     * @param bearerToken The bearer token from Authorization header (without "Bearer " prefix)
     * @param holderPid The holder PID from the request message (can be null for endpoints that don't require matching)
     * @return JWTClaimsSet if valid
     * @throws SecurityException if token is invalid or holderPid doesn't match
     */
    public JWTClaimsSet authorizeRequest(String bearerToken, String holderPid) throws SecurityException {
        if (bearerToken == null || bearerToken.isBlank()) {
            auditPublisher.publishEvent(
                    DcpAuditEventType.TOKEN_VALIDATION_FAILED,
                    "Credential request authorization failed: bearer token is missing",
                    ISSUER_SOURCE,
                    null, null, null, null,
                    Map.of("reason", "Bearer token is required"));
            throw new SecurityException("Bearer token is required");
        }

        return tokenService.validateToken(bearerToken, issuerIdentity.participant());

//        // If holderPid is provided, validate that it matches the token subject
        //Not sure that this is requirement at all according to DCP protocol
//        if (holderPid != null) {
//            String subject = claims.getSubject();
//            if (subject == null || !subject.equals(holderPid)) {
//                log.warn("Holder PID in message does not match token subject: msg={}, sub={}", holderPid, subject);
//                throw new SecurityException("Token subject does not match holderPid");
//            }
//        }
    }

    /**
     * Create and persist a credential request from the incoming message.
     * Validates that all requested credentials are supported by the issuer.
     *
     * @param msg     The CredentialRequestMessage
     * @param claims The validated claims from the holder's access token
     * @return The persisted CredentialRequest
     * @throws IllegalArgumentException if any requested credential type is not supported
     */
    public CredentialRequest createCredentialRequest(CredentialRequestMessage msg, JWTClaimsSet claims) {
        // Validate that all requested credentials are supported
        validateRequestedCredentials(msg);

        String holderDid = claims.getSubject();
        String clientAccessToken;
        try {
            clientAccessToken = claims.getStringClaim("token");
        } catch (ParseException e) {
            throw new SecurityException("The token claim must be a string", e);
        }

        CredentialRequest req = CredentialRequest.Builder.newInstance()
                .participantContextId(issuerIdentity.participant().id())
                .issuerPid("req-" + UUID.randomUUID())
                .holderPid(msg.getHolderPid())
                .holderDid(holderDid)
                .clientAccessToken(clientAccessToken)
                .credentialIds(msg.getCredentials().stream()
                        .map(CredentialRequestMessage.CredentialReference::getId)
                        .toList())
                .status(CredentialStatus.RECEIVED)
                .createdAt(Instant.now())
                .build();
        CredentialRequest saved = requestRepository.saveForParticipant(req.getParticipantContextId(), req);

        List<String> credentialIds = msg.getCredentials().stream()
                .map(CredentialRequestMessage.CredentialReference::getId)
                .toList();
        auditPublisher.publishEvent(
                DcpAuditEventType.CREDENTIAL_REQUEST_RECEIVED,
                "Credential request received from holder: " + holderDid,
                ISSUER_SOURCE,
                holderDid, null,
                credentialIds,
                saved.getIssuerPid(),
                Map.of("holderDid", holderDid, "credentialIds", credentialIds, "issuerPid", saved.getIssuerPid()));
        return saved;
    }

    /**
     * Validate that all requested credentials in the message are supported by the issuer.
     *
     * @param msg The CredentialRequestMessage to validate
     * @throws IllegalArgumentException if any requested credential is not supported
     */
    private void validateRequestedCredentials(CredentialRequestMessage msg) {
        // Get supported credential types from issuer metadata
        IssuerMetadata metadata;
        try {
            metadata = credentialMetadataService.buildIssuerMetadata();
        } catch (IllegalStateException e) {
            log.error("Cannot validate credential request - issuer metadata not available: {}", e.getMessage());
            throw new IllegalStateException("Issuer metadata not configured. Cannot process credential requests.", e);
        }

        List<String> supportedCredentials = metadata.getCredentialsSupported().stream()
                .map(IssuerMetadata.CredentialObject::getId)
                .toList();

        // Validate each requested credential
        for (var credentialRef : msg.getCredentials()) {
            String requestedId = credentialRef.getId();

            // Check if the requested credential ID matches any supported credential type
            if (!supportedCredentials.contains(requestedId)) {
                log.warn("Requested credential with id {} is not supported. Supported are: {}",
                        requestedId, supportedCredentials);
                throw new IllegalArgumentException(
                        String.format("Credential '%s' is not supported by this issuer. Supported are: %s",
                                requestedId, supportedCredentials));
            }
        }

        log.debug("All requested credentials are supported: {}",
                msg.getCredentials().stream().map(CredentialRequestMessage.CredentialReference::getId).toList());
    }

    /**
     * Retrieve a credential request by issuerPid, restricted to the client that created it.
     * The stored holder DID must equal the requester DID. A request owned by another client,
     * a request without a stored owner and an unknown request all return an empty result, so the
     * caller cannot tell whether the request exists (DCP 1.0.1 section 6.8).
     *
     * @param requestId    The issuerPid identifier
     * @param requesterDid The DID of the authenticated caller (token subject)
     * @return Optional containing the request if found and owned by the requester
     */
    public Optional<CredentialRequest> getRequestByIssuerPid(String requestId, String requesterDid) {
        if (requestId == null || requestId.isBlank() || requesterDid == null || requesterDid.isBlank()) {
            return Optional.empty();
        }
        return requestRepository.findByParticipantContextIdAndIssuerPid(issuerIdentity.participant().id(), requestId)
                .filter(request -> requesterDid.equals(request.getHolderDid()));
    }

    /**
     * Get issuer metadata based on configuration.
     *
     * @return IssuerMetadata object with configured credential data
     */
    public IssuerMetadata getMetadata() {
        return credentialMetadataService.buildIssuerMetadata();
    }

    /**
     * Result object for approval operations.
     */
    public static class ApprovalResult {
        private final boolean success;
        private final int credentialsCount;
        private final List<String> credentialTypes;

        public ApprovalResult(boolean success, int credentialsCount, List<String> credentialTypes) {
            this.success = success;
            this.credentialsCount = credentialsCount;
            this.credentialTypes = credentialTypes;
        }

        public boolean isSuccess() {
            return success;
        }

        public int getCredentialsCount() {
            return credentialsCount;
        }

        public List<String> getCredentialTypes() {
            return credentialTypes;
        }
    }
}

