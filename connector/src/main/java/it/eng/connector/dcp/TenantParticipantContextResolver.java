package it.eng.connector.dcp;

import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.tools.service.TenantContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.AntPathMatcher;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Resolves DCP protocol routes by path and Holder administration routes by authenticated tenant context.
 */
public class TenantParticipantContextResolver implements ParticipantContextResolver {

    private final ParticipantContextResolver pathResolver;
    private final List<String> holderAdministrationPaths;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    /**
     * Creates the resolver.
     *
     * @param pathResolver resolves participant-prefixed protocol routes
     * @param holderAdministrationPaths patterns for Holder administration endpoints
     */
    public TenantParticipantContextResolver(ParticipantContextResolver pathResolver,
                                            List<String> holderAdministrationPaths) {
        this.pathResolver = Objects.requireNonNull(pathResolver, "pathResolver");
        this.holderAdministrationPaths = List.copyOf(holderAdministrationPaths);
    }

    /**
     * Resolves a protocol participant from its path or a Holder admin participant from the authenticated tenant.
     *
     * @param request the inbound request
     * @return the participant context ID, or empty when the request does not address one
     */
    @Override
    public Optional<String> resolve(HttpServletRequest request) {
        Optional<String> routedParticipant = pathResolver.resolve(request);
        if (routedParticipant.isPresent()) {
            return routedParticipant;
        }

        String path = pathWithinApplication(request);
        boolean holderAdministrationRequest = holderAdministrationPaths.stream()
                .anyMatch(pattern -> pathMatcher.match(pattern, path));
        if (!holderAdministrationRequest) {
            return Optional.empty();
        }

        return Optional.ofNullable(TenantContextHolder.getTenantId())
                .filter(tenantId -> !tenantId.isBlank());
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath + "/")) {
            return path.substring(contextPath.length());
        }
        return path;
    }
}
