package it.eng.connector.dcp;

import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.tools.service.TenantContextHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Sets connector tenant attribution for enabled path-routed DCP requests.
 */
public class TenantParticipantContextFilter extends OncePerRequestFilter {

    private final ParticipantContextResolver resolver;
    private final ParticipantContextProvider provider;

    /**
     * Creates the filter with the participant resolver and provider.
     *
     * @param resolver the DCP request participant resolver
     * @param provider the tenant-backed participant provider
     */
    public TenantParticipantContextFilter(ParticipantContextResolver resolver,
                                         ParticipantContextProvider provider) {
        this.resolver = resolver;
        this.provider = provider;
    }

    /**
     * Resolves the participant and scopes connector tenant context to the request.
     *
     * @param request the current HTTP request
     * @param response the current HTTP response
     * @param filterChain the remaining servlet filter chain
     * @throws ServletException if downstream request processing fails
     * @throws IOException if downstream request processing fails
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            TenantContextHolder.clear();
            resolver.resolve(request)
                    .flatMap(provider::findEnabled)
                    .ifPresent(participant -> TenantContextHolder.setTenantId(participant.id()));
            filterChain.doFilter(request, response);
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * Skips requests that do not resolve to a path-addressed DCP participant.
     *
     * @param request the current HTTP request
     * @return {@code true} when the request addresses no participant
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return resolver.resolve(request).isEmpty();
    }
}
