package it.eng.dcp.common.security;

import it.eng.dcp.common.config.DcpProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The endpoints of the DCP library, grouped by how they are authenticated.
 *
 * <p>A host reads the groups to build its own security chains; the standalone default chains of
 * {@link DcpDefaultSecurityConfiguration} are built from them. The groups hold Ant-style path patterns
 * ({@code **} only as the last element) and no Spring Security types, so a host without Spring Security can
 * read them. They are computed from the configured base paths ({@code dcp.base-path.dcp},
 * {@code dcp.base-path.issuer}).
 *
 * <ul>
 *   <li>Protocol endpoints are called by other dataspace participants and authenticated with a Self-Issued
 *       ID Token (DCP v1.0.1 §4.3.3). They sit below the base paths, with and without a participant prefix.</li>
 *   <li>Administration endpoints are local APIs. Each pattern names the authority that protects it; how a host
 *       authenticates the caller is the host's decision.</li>
 *   <li>Public endpoints need no credentials: the DID document of a DID without a path and the status lists.
 *       DID documents of DIDs with a path are served at {@code /<path>/did.json}; use
 *       {@link #isDidDocumentPath(String)} to match them.</li>
 * </ul>
 *
 * <p>A public endpoint can sit below a protocol or administration pattern, for example the status list path
 * below {@code /issuer/**} or a DID document below {@code /api/issuer}. A host must therefore evaluate the
 * public group first.
 *
 * @param protocolPaths           path patterns of the DCP-authenticated protocol endpoints
 * @param administrationEndpoints path patterns of the administration endpoints with the authority each requires
 * @param publicPaths             path patterns of the endpoints that need no credentials
 */
public record DcpEndpointGroups(
        List<String> protocolPaths,
        List<AdministrationEndpoint> administrationEndpoints,
        List<String> publicPaths) {

    /** File name of a {@code did:web} DID document. */
    public static final String DID_DOCUMENT_FILE_NAME = "did.json";

    /** Path of the DID document of a DID without a path. */
    public static final String ROOT_DID_DOCUMENT_PATH = "/.well-known/" + DID_DOCUMENT_FILE_NAME;

    private static final String DID_DOCUMENT_SUFFIX = "/" + DID_DOCUMENT_FILE_NAME;

    private static final String ACTUATOR_PREFIX = "/actuator/";

    /**
     * An administration endpoint and the authority a caller needs on it.
     *
     * @param pathPattern the path pattern of the endpoint
     * @param authority   the authority required on every request matching the pattern
     */
    public record AdministrationEndpoint(String pathPattern, String authority) {
    }

    /**
     * Copies the lists so the groups cannot be changed after construction.
     *
     * @param protocolPaths           path patterns of the protocol endpoints
     * @param administrationEndpoints the administration endpoints
     * @param publicPaths             path patterns of the public endpoints
     */
    public DcpEndpointGroups {
        protocolPaths = List.copyOf(protocolPaths);
        administrationEndpoints = List.copyOf(administrationEndpoints);
        publicPaths = List.copyOf(publicPaths);
    }

    /**
     * Computes the groups from the configured base paths.
     *
     * @param properties the DCP properties holding the base paths
     * @return the endpoint groups
     */
    public static DcpEndpointGroups from(DcpProperties properties) {
        Objects.requireNonNull(properties, "properties");
        return of(properties.getBasePath().getDcp(), properties.getBasePath().getIssuer());
    }

    /**
     * Computes the groups from the base paths of the Credential Service and the Issuer Service.
     *
     * @param dcpBasePath    base path of the Credential Service endpoints, for example {@code dcp}
     * @param issuerBasePath base path of the Issuer Service endpoints, for example {@code issuer}
     * @return the endpoint groups
     */
    public static DcpEndpointGroups of(String dcpBasePath, String issuerBasePath) {
        String dcp = normalize(dcpBasePath);
        String issuer = normalize(issuerBasePath);

        List<String> protocol = new ArrayList<>();
        for (String base : List.of(dcp, issuer)) {
            protocol.add("/" + base + "/**");
            protocol.add("/*/" + base + "/**");
        }

        List<AdministrationEndpoint> administration = List.of(
                new AdministrationEndpoint("/api/issuer/**", DcpAuthorities.DCP_ISSUER_ADMIN),
                new AdministrationEndpoint("/api/did/**", DcpAuthorities.DCP_HOLDER_ADMIN),
                new AdministrationEndpoint("/api/key/**", DcpAuthorities.DCP_HOLDER_ADMIN),
                new AdministrationEndpoint("/api/v1/dcp/**", DcpAuthorities.DCP_HOLDER_ADMIN),
                new AdministrationEndpoint("/api/dev/token/**", DcpAuthorities.DCP_HOLDER_ADMIN));

        List<String> publicPaths = List.of(
                ROOT_DID_DOCUMENT_PATH,
                "/" + issuer + "/status/**",
                "/*/" + issuer + "/status/**");

        return new DcpEndpointGroups(protocol, administration, publicPaths);
    }

    /**
     * Lists the path patterns of every administration endpoint.
     *
     * @return the administration path patterns
     */
    public List<String> administrationPaths() {
        return administrationEndpoints.stream().map(AdministrationEndpoint::pathPattern).toList();
    }

    /**
     * Tells whether a path, relative to the application, is the location of a {@code did:web} DID document
     * ({@code /<path>/did.json} at any depth). Paths below {@code /actuator/} never match, because actuator
     * endpoints take path variables.
     *
     * @param path the request path without the context path
     * @return {@code true} if the path ends with {@code /did.json} and is not an actuator path
     */
    public static boolean isDidDocumentPath(String path) {
        return path != null && path.endsWith(DID_DOCUMENT_SUFFIX) && !path.startsWith(ACTUATOR_PREFIX);
    }

    private static String normalize(String basePath) {
        String value = Objects.requireNonNull(basePath, "basePath").strip();
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            throw new IllegalArgumentException("A DCP base path must not be blank");
        }
        return value;
    }
}
