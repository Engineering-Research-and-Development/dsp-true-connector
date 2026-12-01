package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.ParticipantContext;

import java.io.IOException;

/**
 * Verifies the Self-Issued ID Token of an inbound DCP protocol call (DCP v1.0.1 §4.3.3).
 *
 * <p>The Verifier module implements this; the authentication component depends on the abstraction only.
 */
@FunctionalInterface
public interface DcpCallerVerifier {

    /**
     * Verifies a Self-Issued ID Token and the credentials of its issuer.
     *
     * @param selfIssuedIdToken the bearer token, without the {@code Bearer } prefix
     * @param participant       the participant the request is routed to; the token's {@code aud} must be its DID
     * @return the verified caller
     * @throws SecurityException if the token or the presented credentials are invalid
     * @throws IOException       if the caller's Credential Service cannot be reached
     */
    DcpCaller verify(String selfIssuedIdToken, ParticipantContext participant) throws IOException;
}
