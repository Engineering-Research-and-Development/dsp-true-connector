package it.eng.dcp.common.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

import java.io.IOException;

/**
 * Authenticates a Self-Issued ID Token through a {@link DcpCallerVerifier}.
 *
 * <p>The provider never returns {@code null} for a {@link DcpBearerToken}: every verification failure is an
 * {@link AuthenticationException}, so a failed DCP validation cannot fall through to another provider or
 * continue as anonymous. Tokens and credential payloads are not logged.
 */
@Slf4j
public class DcpAuthenticationProvider implements AuthenticationProvider {

    private final DcpCallerVerifier verifier;

    /**
     * Creates the provider.
     *
     * @param verifier the verifier of Self-Issued ID Tokens
     */
    public DcpAuthenticationProvider(DcpCallerVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        DcpBearerToken bearerToken = (DcpBearerToken) authentication;
        try {
            DcpCaller caller = verifier.verify(bearerToken.getToken(), bearerToken.getParticipant());
            log.debug("DCP caller {} authenticated for participant {}", caller.callerDid(),
                    caller.participantContext().id());
            return new DcpCallerAuthentication(caller);
        } catch (SecurityException e) {
            log.debug("DCP authentication rejected: {}", e.getMessage());
            throw new BadCredentialsException("DCP authentication failed", e);
        } catch (IOException e) {
            log.warn("DCP authentication could not reach the caller's Credential Service: {}", e.getMessage());
            throw new AuthenticationServiceException("DCP authentication failed", e);
        } catch (RuntimeException e) {
            log.warn("DCP authentication error: {}", e.getMessage());
            throw new AuthenticationServiceException("DCP authentication failed", e);
        }
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return DcpBearerToken.class.isAssignableFrom(authentication);
    }
}
