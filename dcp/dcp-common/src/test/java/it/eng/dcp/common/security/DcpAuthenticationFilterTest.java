package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class DcpAuthenticationFilterTest {

    private static final String VERIFIER_DID = "did:web:verifier";
    private static final ParticipantContext PARTICIPANT = new ParticipantContext("default", VERIFIER_DID,
            new SigningKeyReference("eckey.p12", "alias"), List.of(), Map.of(), null, ParticipantState.ENABLED);

    private final List<AuthenticationException> rejections = new ArrayList<>();
    private final AuthenticationEntryPoint entryPoint = (request, response, exception) -> {
        rejections.add(exception);
        response.setStatus(401);
    };
    private final FilterChain chain = mock(FilterChain.class);
    private final ParticipantContextResolver resolver = request -> Optional.of("default");
    private final ParticipantContextProvider provider = id -> "default".equals(id) ? Optional.of(PARTICIPANT) : Optional.empty();

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        request = new MockHttpServletRequest("POST", "/engineering-a/catalog/request");
        response = new MockHttpServletResponse();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private DcpAuthenticationFilter filter(DcpCallerVerifier verifier) {
        return filter(new ProviderManager(new DcpAuthenticationProvider(verifier)), resolver);
    }

    private DcpAuthenticationFilter filter(AuthenticationManager manager, ParticipantContextResolver participantResolver) {
        return new DcpAuthenticationFilter(manager, participantResolver, provider, entryPoint);
    }

    @Test
    @DisplayName("A valid Self-Issued ID Token on a tenant path authenticates the caller and continues the chain")
    void validToken_authenticatesAndContinues() throws Exception {
        request.addHeader("Authorization", "Bearer si-token");
        DcpCaller caller = new DcpCaller("did:web:holder", PARTICIPANT, Map.of(), List.of("scope"));
        DcpAuthenticationFilter filter = filter((token, participant) -> {
            assertEquals("si-token", token);
            assertEquals(VERIFIER_DID, participant.did());
            return caller;
        });

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertEquals("did:web:holder", SecurityContextHolder.getContext().getAuthentication().getName());
        assertEquals(caller, SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        assertEquals(0, rejections.size());
    }

    @Test
    @DisplayName("An invalid token is answered with 401 and the chain is not continued")
    void invalidToken_rejected() throws Exception {
        request.addHeader("Authorization", "Bearer bad");
        DcpAuthenticationFilter filter = filter((token, participant) -> {
            throw new SecurityException("invalid");
        });

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(1, rejections.size());
    }

    @Test
    @DisplayName("A token whose aud is not the routed participant's DID is rejected with 401")
    void audienceMismatch_rejected() throws Exception {
        request.addHeader("Authorization", "Bearer other-aud");
        DcpAuthenticationFilter filter = filter((token, participant) -> {
            if (!"did:web:someone-else".equals(participant.did())) {
                throw new SecurityException("aud does not match the participant DID");
            }
            return new DcpCaller("did:web:holder", participant, Map.of(), List.of());
        });

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    @DisplayName("A request without a bearer token is answered with 401")
    void noBearer_rejected() throws Exception {
        DcpAuthenticationFilter filter = filter((token, participant) -> {
            throw new AssertionError("the verifier must not be called");
        });

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    @DisplayName("A non-bearer Authorization header is answered with 401")
    void nonBearerScheme_rejected() throws Exception {
        request.addHeader("Authorization", "Basic dXNlcjpwYXNz");
        DcpAuthenticationFilter filter = filter((token, participant) -> {
            throw new AssertionError("the verifier must not be called");
        });

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    @DisplayName("A request that resolves to no enabled participant is answered with 401")
    void unresolvedParticipant_rejected() throws Exception {
        request.addHeader("Authorization", "Bearer si-token");
        DcpAuthenticationFilter filter = filter(
                new ProviderManager(new DcpAuthenticationProvider((token, participant) -> {
                    throw new AssertionError("the verifier must not be called");
                })),
                req -> Optional.of("unknown"));

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
        assertInstanceOf(AuthenticationException.class, rejections.get(0));
    }

    @Test
    @DisplayName("A manager result that is not authenticated is answered with 401")
    void notAuthenticatedResult_rejected() throws Exception {
        request.addHeader("Authorization", "Bearer si-token");
        AuthenticationManager manager = authentication -> null;

        filter(manager, resolver).doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    @DisplayName("An unreachable Credential Service is answered with 401")
    void ioFailure_rejected() throws Exception {
        request.addHeader("Authorization", "Bearer si-token");
        DcpAuthenticationFilter filter = filter((token, participant) -> {
            throw new IOException("unreachable");
        });

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }
}
