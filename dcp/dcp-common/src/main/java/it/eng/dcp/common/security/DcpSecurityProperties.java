package it.eng.dcp.common.security;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Switches of the standalone default security chains ({@code dcp.security.*}).
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "dcp.security")
public class DcpSecurityProperties {

    /** Authentication of the protocol endpoints by the default protocol chain. */
    private ProtocolAuthentication protocolAuthentication = new ProtocolAuthentication();

    /**
     * Authentication of the protocol endpoints by the default protocol chain.
     */
    @Getter
    @Setter
    public static class ProtocolAuthentication {

        /**
         * Authenticate every protocol request in the chain with the {@link DcpAuthenticationFilter}, which
         * needs a {@link DcpCallerVerifier} bean. Off by default: the protocol endpoints of the Issuer and
         * the Holder validate the Self-Issued ID Token themselves, as their role requires, and a verifier that
         * queries the caller's credentials would reject a legitimate call to them.
         */
        private boolean enabled;
    }
}
