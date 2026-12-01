package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DcpAuthenticationProviderTest {

    private static final ParticipantContext PARTICIPANT = new ParticipantContext("default", "did:web:verifier",
            new SigningKeyReference("eckey.p12", "alias"), List.of(), Map.of(), null, ParticipantState.ENABLED);
    private static final DcpCaller CALLER = new DcpCaller("did:web:holder", PARTICIPANT,
            Map.of("scope", "MembershipCredential"), List.of("MembershipCredential"));

    @Test
    @DisplayName("A verified caller is authenticated with ROLE_CONNECTOR and the verified DID as name")
    void authenticate_validToken_returnsCallerAuthentication() {
        DcpAuthenticationProvider provider = new DcpAuthenticationProvider((token, participant) -> {
            assertEquals("token", token);
            assertSame(PARTICIPANT, participant);
            return CALLER;
        });

        Authentication result = provider.authenticate(new DcpBearerToken("token", PARTICIPANT));

        assertTrue(result.isAuthenticated());
        assertEquals("did:web:holder", result.getName());
        assertSame(CALLER, result.getPrincipal());
        assertNull(result.getCredentials());
        assertEquals("ROLE_CONNECTOR", result.getAuthorities().iterator().next().getAuthority());
    }

    @Test
    @DisplayName("A rejected token is a BadCredentialsException, never null")
    void authenticate_securityException_throwsBadCredentials() {
        DcpAuthenticationProvider provider = new DcpAuthenticationProvider((token, participant) -> {
            throw new SecurityException("aud does not match");
        });

        assertThrows(BadCredentialsException.class,
                () -> provider.authenticate(new DcpBearerToken("token", PARTICIPANT)));
    }

    @Test
    @DisplayName("An unreachable Credential Service is an AuthenticationServiceException")
    void authenticate_ioException_throwsAuthenticationService() {
        DcpAuthenticationProvider provider = new DcpAuthenticationProvider((token, participant) -> {
            throw new IOException("unreachable");
        });

        assertThrows(AuthenticationServiceException.class,
                () -> provider.authenticate(new DcpBearerToken("token", PARTICIPANT)));
    }

    @Test
    @DisplayName("An unexpected verifier error is an AuthenticationServiceException")
    void authenticate_runtimeException_throwsAuthenticationService() {
        DcpAuthenticationProvider provider = new DcpAuthenticationProvider((token, participant) -> {
            throw new IllegalStateException("boom");
        });

        assertThrows(AuthenticationServiceException.class,
                () -> provider.authenticate(new DcpBearerToken("token", PARTICIPANT)));
    }

    @Test
    @DisplayName("Only DcpBearerToken is supported")
    void supports_onlyDcpBearerToken() {
        DcpAuthenticationProvider provider = new DcpAuthenticationProvider((token, participant) -> CALLER);

        assertTrue(provider.supports(DcpBearerToken.class));
        assertFalse(provider.supports(UsernamePasswordAuthenticationToken.class));
        assertInstanceOf(DcpBearerToken.class, new DcpBearerToken("t", PARTICIPANT));
    }
}
