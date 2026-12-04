package it.eng.dcp.common.rest;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.model.DidDocument;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantNotFoundException;
import it.eng.dcp.common.participant.RequestParticipantContext;
import it.eng.dcp.common.service.did.DidDocumentService;
import it.eng.dcp.common.util.DidPathResolver;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPatternParser;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Unified DID Document controller supporting multiple endpoint patterns.
 *
 * <p>Supports the W3C DID:web locations: {@code /.well-known/did.json} for a DID without a path and
 * {@code /{pathSegments}/did.json} for a DID with a path. Fixed mode may keep the root route as a compatibility
 * alias for a path DID; path mode never serves an unscoped root document.
 *
 * <p>Fixed-mode endpoints are registered from the configured DID. Path mode registers one generic route and
 * selects the document from the request's participant context.
 *
 * <p><strong>Examples:</strong>
 * <ul>
 *   <li>DID: {@code did:web:localhost:8080} → {@code /.well-known/did.json}</li>
 *   <li>DID: {@code did:web:localhost:8084:issuer} → {@code /issuer/did.json}</li>
 *   <li>DID: {@code did:web:localhost:8080:api:v1:issuer} →
 *     <ul>
 *       <li>{@code /api/v1/issuer/did.json} (canonical)</li>
 *       <li>{@code /issuer/did.json} (optional legacy alias)</li>
 *     </ul>
 *   </li>
 * </ul>
 *
 * <p><strong>Configuration:</strong>
 * <pre>
 * dcp.connector-did=did:web:localhost:8084:issuer
 * dcp.auto-register-path-endpoints=true   # Enable automatic path endpoint registration
 * dcp.enable-legacy-endpoints=true         # Enable last-segment aliases for deep paths
 * </pre>
 *
 * <p>In single-module deployments (holder-only, issuer-only, verifier-only), the
 * module's configuration will be used. In multi-module test scenarios, the @Primary
 * configuration (typically holder) will be used.
 *
 * @see DidPathResolver
 * @see DcpProperties
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Slf4j
public class GenericDidDocumentController implements InitializingBean {

    private static final String PARTICIPANT_DID_DOCUMENT_PATH = "/{participantContextId}/did.json";

    private final DidDocumentService didDocumentService;
    private final DcpProperties dcpProperties;
    private final RequestMappingHandlerMapping handlerMapping;
    private final ParticipantContextProvider participantContextProvider;
    private final RequestParticipantContext requestParticipantContext;

    /**
     * Constructor.
     *
     * @param didDocumentService service for DID document operations
     * @param dcpProperties DCP configuration properties
     * @param handlerMapping Spring handler mapping for dynamic endpoint registration
     * @param participantContextProvider provider of the participant whose DID document is served
     * @param requestParticipantContext resolves an enabled participant from a request
     */
    @Autowired
    public GenericDidDocumentController(
            DidDocumentService didDocumentService,
            DcpProperties dcpProperties,
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
            ParticipantContextProvider participantContextProvider,
            RequestParticipantContext requestParticipantContext) {
        this.didDocumentService = didDocumentService;
        this.dcpProperties = dcpProperties;
        this.handlerMapping = handlerMapping;
        this.participantContextProvider = participantContextProvider;
        this.requestParticipantContext = requestParticipantContext;

        log.info("GenericDidDocumentController initialized");
        log.info("DID: {}", dcpProperties.getConnectorDid());
        log.info("Auto-register path endpoints: {}", dcpProperties.isAutoRegisterPathEndpoints());
        log.info("Enable legacy endpoints: {}", dcpProperties.isEnableLegacyEndpoints());
    }

    /**
     * Serves a DID document at the root well-known location in fixed mode.
     *
     * <p><strong>Endpoint:</strong> {@code GET /.well-known/did.json}
     *
     * @return DID document in JSON format
     * @throws ParticipantNotFoundException if path mode is active or a path DID's legacy alias is disabled
     */
    @GetMapping(value = "/.well-known/did.json")
    public ResponseEntity<DidDocument> getDidDocument() {
        log.debug("Serving DID document from well-known endpoint (no path)");
        DidDocument didDocument = didDocumentService.provideDidDocument(servedRootParticipant());
        return ResponseEntity.ok(didDocument);
    }

    /**
     * Registers DID document endpoints based on the configured participant resolver and DID path.
     * Called during bean initialization (after all properties are set).
     *
     * <p>Path mode registers one {@code /{participantContextId}/did.json} handler. Fixed mode registers the exact
     * configured DID path and any enabled compatibility routes.
     *
     * @throws Exception if endpoint registration fails
     */
    @Override
    public void afterPropertiesSet() throws Exception {
        // Ensure the handler mapping uses PathPatternParser (Spring Boot 3.x default)
        if (handlerMapping.getPatternParser() == null) {
            log.warn("HandlerMapping PatternParser is null, setting PathPatternParser explicitly");
            handlerMapping.setPatternParser(new PathPatternParser());
        }

        if (dcpProperties.getParticipant().getResolver() == DcpProperties.ParticipantResolver.PATH) {
            if (dcpProperties.isAutoRegisterPathEndpoints()) {
                registerParticipantDidDocumentEndpoint();
            } else {
                log.info("Automatic DID path endpoint registration is disabled.");
            }
            return;
        }

        String connectorDid = dcpProperties.getConnectorDid();

        if (connectorDid == null || connectorDid.isBlank()) {
            log.warn("Connector DID is not configured. Skipping dynamic endpoint registration.");
            return;
        }

        // Extract path segments from configured DID
        List<String> pathSegments = DidPathResolver.extractPathSegments(connectorDid);

        if (pathSegments.isEmpty()) {
            log.info("DID has no path segments. Only /.well-known/did.json will be available.");
            return;
        }

        log.info("DID has {} path segment(s): {}", pathSegments.size(), pathSegments);

        if (!dcpProperties.isAutoRegisterPathEndpoints()) {
            log.info("Auto-registration of path endpoints is disabled. Skipping dynamic registration.");
            return;
        }

        // Register the exact DID-derived path.
        registerDidDocumentPathEndpoint(pathSegments);

        // Keep the prior path-scoped well-known route available for compatibility.
        registerPathSpecificWellKnownEndpoint(pathSegments);

        // Register legacy convenience endpoint (if enabled)
        if (dcpProperties.isEnableLegacyEndpoints()) {
            registerLegacyConvenienceEndpoint(pathSegments);
        }

        log.info("Dynamic endpoint registration complete");
    }

    /**
     * Registers the canonical path-specific DID document endpoint.
     *
     * <p>Examples:
     * <ul>
     *   <li>Path ["issuer"] → {@code /issuer/did.json}</li>
     *   <li>Path ["api", "v1", "issuer"] → {@code /api/v1/issuer/did.json}</li>
     * </ul>
     *
     * @param pathSegments list of path segments from DID
     */
    private void registerDidDocumentPathEndpoint(List<String> pathSegments) {
        String endpointPath = DidPathResolver.buildDidDocumentEndpointPath(pathSegments);

        try {
            // Get the handler method for serving DID documents
            Method handlerMethod = this.getClass().getMethod("serveDidDocument");

            // Get the builder configuration from handler mapping (now with PathPatternParser set)
            RequestMappingInfo.BuilderConfiguration config = handlerMapping.getBuilderConfiguration();

            // Create request mapping info using the handler mapping's configuration
            // This ensures we use PathPatternParser instead of AntPathMatcher
            RequestMappingInfo mappingInfo = RequestMappingInfo
                    .paths(endpointPath)
                    .methods(RequestMethod.GET)
                    .produces(MediaType.APPLICATION_JSON_VALUE)
                    .options(config)
                    .build();

            // Register the mapping
            handlerMapping.registerMapping(mappingInfo, this, handlerMethod);

            log.info("Registered DID document endpoint: GET {}", endpointPath);
        } catch (NoSuchMethodException e) {
            log.error("Failed to register DID document endpoint: {}", e.getMessage(), e);
        }
    }

    /**
     * Registers the prior path-scoped well-known route for compatibility.
     *
     * @param pathSegments list of path segments from the configured DID
     */
    private void registerPathSpecificWellKnownEndpoint(List<String> pathSegments) {
        String endpointPath = DidPathResolver.buildWellKnownEndpointPath(pathSegments);

        try {
            Method handlerMethod = this.getClass().getMethod("serveDidDocument");
            RequestMappingInfo mappingInfo = RequestMappingInfo
                    .paths(endpointPath)
                    .methods(RequestMethod.GET)
                    .produces(MediaType.APPLICATION_JSON_VALUE)
                    .options(handlerMapping.getBuilderConfiguration())
                    .build();
            handlerMapping.registerMapping(mappingInfo, this, handlerMethod);
            log.info("Registered compatibility DID endpoint: GET {}", endpointPath);
        } catch (NoSuchMethodException e) {
            log.error("Failed to register compatibility DID endpoint: {}", e.getMessage(), e);
        }
    }

    /**
     * Registers one generic DID route for all path-resolved participants.
     */
    private void registerParticipantDidDocumentEndpoint() {
        try {
            Method handlerMethod = this.getClass().getMethod("serveParticipantDidDocument", HttpServletRequest.class);
            RequestMappingInfo mappingInfo = RequestMappingInfo
                    .paths(PARTICIPANT_DID_DOCUMENT_PATH)
                    .methods(RequestMethod.GET)
                    .produces(MediaType.APPLICATION_JSON_VALUE)
                    .options(handlerMapping.getBuilderConfiguration())
                    .build();
            handlerMapping.registerMapping(mappingInfo, this, handlerMethod);
            log.info("Registered participant DID endpoint: GET {}", PARTICIPANT_DID_DOCUMENT_PATH);
        } catch (NoSuchMethodException e) {
            log.error("Failed to register participant DID endpoint: {}", e.getMessage(), e);
        }
    }

    /**
     * Registers legacy convenience endpoint for backward compatibility.
     * Uses only the last path segment (typically the role name).
     *
     * <p>Examples:
     * <ul>
     *   <li>Path ["issuer"] → {@code /issuer/did.json}</li>
     *   <li>Path ["api", "v1", "issuer"] → {@code /issuer/did.json} (uses last segment)</li>
     * </ul>
     *
     * @param pathSegments list of path segments from DID
     */
    private void registerLegacyConvenienceEndpoint(List<String> pathSegments) {
        String legacyPath = DidPathResolver.buildLegacyEndpointPath(pathSegments);

        if (legacyPath == null || legacyPath.equals(DidPathResolver.buildDidDocumentEndpointPath(pathSegments))) {
            log.debug("No legacy path to register");
            return;
        }

        try {
            // Get the handler method
            Method handlerMethod = this.getClass().getMethod("serveDidDocument");

            // Get the builder configuration from handler mapping (now with PathPatternParser set)
            RequestMappingInfo.BuilderConfiguration config = handlerMapping.getBuilderConfiguration();

            // Create request mapping info using the handler mapping's configuration
            // This ensures we use PathPatternParser instead of AntPathMatcher
            RequestMappingInfo mappingInfo = RequestMappingInfo
                    .paths(legacyPath)
                    .methods(RequestMethod.GET)
                    .produces(MediaType.APPLICATION_JSON_VALUE)
                    .options(config)
                    .build();

            // Register the mapping
            handlerMapping.registerMapping(mappingInfo, this, handlerMethod);

            log.info("✓ Registered legacy endpoint: GET {}", legacyPath);
        } catch (NoSuchMethodException e) {
            log.error("Failed to register legacy convenience endpoint: {}", e.getMessage(), e);
        }
    }

    /**
     * Fixed-mode handler for dynamically registered canonical and compatibility endpoints.
     *
     * <p><strong>Note:</strong> This method is called via reflection for dynamically registered fixed-mode routes.
     * The static {@code /.well-known/did.json} endpoint uses {@link #getDidDocument()} directly.
     *
     * @return DID document in JSON format
     */
    public ResponseEntity<DidDocument> serveDidDocument() {
        log.debug("Serving DID document from dynamically registered endpoint");
        DidDocument didDocument = didDocumentService.provideDidDocument(servedParticipant());
        return ResponseEntity.ok(didDocument);
    }

    /**
     * Serves a path-routed participant's DID document.
     *
     * @param request the inbound request containing the participant path
     * @return the participant's DID document
     */
    public ResponseEntity<DidDocument> serveParticipantDidDocument(HttpServletRequest request) {
        ParticipantContext participant = requestParticipantContext.require(request);
        return ResponseEntity.ok(didDocumentService.provideDidDocument(participant));
    }

    /**
     * Returns the configured participant for fixed-mode path endpoints.
     *
     * @return the enabled configured participant
     * @throws ParticipantNotFoundException if path mode is active or the participant is disabled
     */
    private ParticipantContext servedRootParticipant() {
        boolean pathResolver = dcpProperties.getParticipant().getResolver()
                == DcpProperties.ParticipantResolver.PATH;
        boolean pathDidWithoutLegacyAlias = !DidPathResolver.extractPathSegments(dcpProperties.getConnectorDid()).isEmpty()
                && !dcpProperties.isEnableLegacyEndpoints();
        if (pathResolver || pathDidWithoutLegacyAlias) {
            throw new ParticipantNotFoundException("No unscoped DID document for this deployment");
        }
        return servedParticipant();
    }

    private ParticipantContext servedParticipant() {
        if (dcpProperties.getParticipant().getResolver() == DcpProperties.ParticipantResolver.PATH) {
            throw new ParticipantNotFoundException("No unscoped DID document in a path-routed deployment");
        }
        return participantContextProvider.findEnabled(dcpProperties.getParticipant().getId())
                .orElseThrow(() -> new ParticipantNotFoundException("Participant not found"));
    }
}
