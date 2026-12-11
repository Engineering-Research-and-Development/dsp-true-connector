package it.eng.connector.configuration;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import it.eng.tools.auth.jwt.JwtService;
import it.eng.tools.controller.ApiEndpoints;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Filter that validates one kind of JWT access token for an INTERNAL-mode security zone.
 *
 * <p>Reuses {@link JwtService}'s verification logic to avoid duplicating configuration
 * and maintaining multiple sources of truth for the signing key.
 *
 * <p>On successful validation, populates the {@link SecurityContext} with a
 * {@link JwtAuthenticationToken} constructed from mapped claim values.
 *
 * <p>If validation fails (for example, because the token is expired, tampered or belongs to the other
 * INTERNAL security zone), the filter clears the security context and continues unauthenticated so the
 * chain's authorization rule rejects the request.
 */
@Slf4j
public class InternalJwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String INTERNAL_ZONE_PREFIX = ApiEndpoints.INTERNAL_ROOT + "/";

    private static final String ROLE_PREFIX = "ROLE_";

    /**
     * The INTERNAL JWT kind accepted by a security chain.
     */
    public enum TokenKind {
        UI,
        PROTOCOL
    }

    private final JwtService jwtService;
    private final TokenKind tokenKind;
    private final SecurityContextHolderStrategy securityContextHolderStrategy = SecurityContextHolder.getContextHolderStrategy();

    /**
     * Creates a filter for the expected INTERNAL JWT kind.
     *
     * @param jwtService the service used to verify and decode JWT tokens
     * @param tokenKind the token kind accepted by this filter
     */
    public InternalJwtAuthenticationFilter(JwtService jwtService, TokenKind tokenKind) {
        this.jwtService = jwtService;
        this.tokenKind = tokenKind;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        log.debug("Processing INTERNAL JWT request to: {} {}", request.getMethod(), request.getRequestURI());

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
            log.debug("No Bearer token found in Authorization header");
            filterChain.doFilter(request, response);
            return;
        }

        String tokenValue = authHeader.substring(7);
        log.debug("Found Bearer token, attempting to decode...");

        try {
            //TODO find a way to simplify this JWT handling. Either return org.springframework.security.oauth2.jwt.Jwt from JwtService
            // or use a common library to decode and validate the token. Currently, we are using Auth0's JWT library for decoding and validation,
            // but Spring Security has its own JWT handling that could be leveraged to avoid this duplication.
            DecodedJWT decodedJWT = jwtService.verifyAndDecode(tokenValue);

            // Access token validation: reject if it contains token_type = refresh
            String tokenType = decodedJWT.getClaim(JwtService.TOKEN_TYPE_CLAIM).asString();
            if (JwtService.REFRESH_TOKEN_TYPE.equals(tokenType)) {
                throw new JWTVerificationException("Refresh token cannot be used as an access token");
            }
            if (!isExpectedTokenKind(decodedJWT)) {
                throw new JWTVerificationException("JWT token kind does not match the security zone");
            }

            log.debug("INTERNAL JWT decoded successfully. Subject: {}", decodedJWT.getSubject());

            List<String> roles = realmRoles(decodedJWT);
            Collection<GrantedAuthority> authorities = Collections.emptySet();
            if (roles != null) {
                authorities = roles.stream()
                        .map(role -> role.toUpperCase(Locale.ROOT))
                        .map(role -> role.startsWith(ROLE_PREFIX) ? role : ROLE_PREFIX + role)
                        .map(SimpleGrantedAuthority::new)
                        .collect(Collectors.toUnmodifiableSet());
            }
            log.debug("Extracted authorities from INTERNAL JWT: {}", authorities);

            // Safe conversion of issuedAt/expiresAt to support older and newer Auth0 JWT dependency versions
            Instant issuedAt = decodedJWT.getIssuedAt() != null ? decodedJWT.getIssuedAt().toInstant() : Instant.now();
            Instant expiresAt = decodedJWT.getExpiresAt() != null ? decodedJWT.getExpiresAt().toInstant() : Instant.now();

            Map<String, Object> headers = Map.of("alg", "HS256", "typ", "JWT");
            Map<String, Object> claims = new HashMap<>();
            claims.put("sub", decodedJWT.getSubject());
            claims.put(JwtService.EMAIL_CLAIM, decodedJWT.getClaim(JwtService.EMAIL_CLAIM).asString());
            claims.put(JwtService.ROLES_CLAIM, roles);
            // Same claim name as in Keycloak tokens, so ApiTenantContextFilter reads one claim in both modes.
            claims.put(JwtService.TENANT_ID_CLAIM, decodedJWT.getClaim(JwtService.TENANT_ID_CLAIM).asString());
            if (decodedJWT.getId() != null) {
                claims.put("jti", decodedJWT.getId());
            }
            claims.put("iat", issuedAt);
            claims.put("exp", expiresAt);

            // Construct Spring Security Jwt and use it to instantiate JwtAuthenticationToken
            Jwt springJwt = new Jwt(tokenValue, issuedAt, expiresAt, headers, claims);
            // sub is the user id; the principal name stays the email, which ownership checks compare against.
            // The protocol token carries no email, so its principal name falls back to sub.
            Authentication authentication = new JwtAuthenticationToken(springJwt, authorities,
                    principalName(decodedJWT));

            SecurityContext context = securityContextHolderStrategy.createEmptyContext();
            context.setAuthentication(authentication);
            securityContextHolderStrategy.setContext(context);

            log.info("INTERNAL JWT Authentication successful for user: {} with roles: {}", decodedJWT.getSubject(), authorities);
        } catch (JWTVerificationException | IllegalArgumentException ex) {
            log.error("INTERNAL JWT validation failed: {}", ex.getMessage());
            securityContextHolderStrategy.clearContext();
        }

        filterChain.doFilter(request, response);
    }

    // The email claim when present, otherwise sub, so the authentication never has a null name.
    private static String principalName(DecodedJWT decodedJWT) {
        String email = decodedJWT.getClaim(JwtService.EMAIL_CLAIM).asString();
        return StringUtils.hasText(email) ? email : decodedJWT.getSubject();
    }

    // Role names are carried under realm_access.roles.
    private static List<String> realmRoles(DecodedJWT decodedJWT) {
        Map<String, Object> realmAccess = decodedJWT.getClaim(JwtService.REALM_ACCESS_CLAIM).asMap();
        if (realmAccess == null || !(realmAccess.get(JwtService.ROLES_CLAIM) instanceof List<?> roles)) {
            return null;
        }
        return roles.stream().map(String::valueOf).toList();
    }

    private boolean isExpectedTokenKind(DecodedJWT decodedJWT) {
        String email = decodedJWT.getClaim(JwtService.EMAIL_CLAIM).asString();
        if (tokenKind == TokenKind.UI) {
            return StringUtils.hasText(email);
        }

        return JwtService.PROTOCOL_TOKEN_SUBJECT.equals(decodedJWT.getSubject())
                && !StringUtils.hasText(email);
    }

    /**
     * Skips the {@code /internal/**} zone, which only internal-call tokens authenticate.
     *
     * <p>The filter is installed only in the admin or DSP protocol chain. This guard prevents it from
     * attempting to interpret an internal-call token if a future chain matcher is broadened.
     *
     * @param request the current HTTP request
     * @return {@code true} for requests to {@code /internal/**}
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + INTERNAL_ZONE_PREFIX);
    }
}
