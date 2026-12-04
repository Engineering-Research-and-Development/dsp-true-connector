package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Authenticates DCP protocol requests with a Self-Issued ID Token (DCP v1.0.1 §4.3.3).
 *
 * <p>The filter applies to every request the host's {@code SecurityFilterChain} routes to it; the chain's
 * matcher decides which paths are DCP-authenticated. It resolves the participant the request is routed to,
 * then delegates to the {@link AuthenticationManager}. A missing or malformed bearer token, an unresolvable
 * participant and a failed verification are all answered by the {@link AuthenticationEntryPoint} (401); the
 * request never continues unauthenticated.
 */
@Slf4j
public class DcpAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthenticationManager authenticationManager;
    private final ParticipantContextResolver participantResolver;
    private final ParticipantContextProvider participantProvider;
    private final AuthenticationEntryPoint authenticationEntryPoint;
    private final SecurityContextHolderStrategy securityContextHolderStrategy = SecurityContextHolder
            .getContextHolderStrategy();

    /**
     * Creates the filter.
     *
     * @param authenticationManager    delegates to {@link DcpAuthenticationProvider}
     * @param participantResolver      determines the participant a request is routed to
     * @param participantProvider      looks the participant up
     * @param authenticationEntryPoint answers an unauthenticated request with 401
     */
    public DcpAuthenticationFilter(AuthenticationManager authenticationManager,
                                   ParticipantContextResolver participantResolver,
                                   ParticipantContextProvider participantProvider,
                                   AuthenticationEntryPoint authenticationEntryPoint) {
        this.authenticationManager = authenticationManager;
        this.participantResolver = participantResolver;
        this.participantProvider = participantProvider;
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())
                || authHeader.substring(BEARER_PREFIX.length()).isBlank()) {
            reject(request, response, new BadCredentialsException("A DCP bearer token is required"));
            return;
        }

        Optional<ParticipantContext> participant = participantResolver.resolve(request)
                .flatMap(participantProvider::findEnabled);
        if (participant.isEmpty()) {
            reject(request, response, new BadCredentialsException("The request is not routed to an enabled participant"));
            return;
        }

        try {
            Authentication result = authenticationManager.authenticate(
                    new DcpBearerToken(authHeader.substring(BEARER_PREFIX.length()).trim(), participant.get()));
            if (result == null || !result.isAuthenticated()) {
                reject(request, response, new BadCredentialsException("DCP authentication failed"));
                return;
            }
            SecurityContext context = securityContextHolderStrategy.createEmptyContext();
            context.setAuthentication(result);
            securityContextHolderStrategy.setContext(context);
        } catch (AuthenticationException e) {
            reject(request, response, e);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException, ServletException {
        securityContextHolderStrategy.clearContext();
        log.debug("DCP authentication rejected for {} {}: {}", request.getMethod(), request.getRequestURI(),
                exception.getMessage());
        authenticationEntryPoint.commence(request, response, exception);
    }
}
