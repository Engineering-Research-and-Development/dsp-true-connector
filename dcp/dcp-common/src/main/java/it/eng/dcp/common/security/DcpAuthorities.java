package it.eng.dcp.common.security;

/**
 * Authorities that protect the DCP administration endpoints.
 *
 * <p>The library documents them and the standalone default security chains enforce them. A host with its own
 * security maps them to its own roles, for example the connector maps both to {@code ADMIN} and
 * {@code SUPER_ADMIN}. See {@link DcpEndpointGroups} for the endpoints each authority protects.
 */
public final class DcpAuthorities {

    /** Required on the Issuer administration API: approve, reject and key rotation. */
    public static final String DCP_ISSUER_ADMIN = "DCP_ISSUER_ADMIN";

    /** Required on the Holder administration API: DID document, key rotation, DCP and token generator endpoints. */
    public static final String DCP_HOLDER_ADMIN = "DCP_HOLDER_ADMIN";

    private DcpAuthorities() {
    }
}
