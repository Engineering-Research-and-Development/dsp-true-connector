package it.eng.connector.dcp;

import it.eng.connector.model.Role;
import it.eng.connector.model.User;
import it.eng.dcp.common.participant.ParticipantAdminAuthorization;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.tools.auth.jwt.JwtService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.security.Principal;
import java.util.Optional;

/**
 * Restricts DCP administration to the authenticated participant's tenant.
 */
public class TenantParticipantAdminAuthorization implements ParticipantAdminAuthorization {

    /**
     * Tells whether the principal may administer the participant.
     *
     * @param principal the authenticated administration principal
     * @param participant the participant to administer
     * @return {@code true} when the principal is a super-admin or an admin bound to this tenant
     */
    @Override
    public boolean isAllowed(Principal principal, ParticipantContext participant) {
        if (!(principal instanceof Authentication authentication) || !authentication.isAuthenticated()) {
            return false;
        }
        if (hasRole(authentication, Role.SUPER_ADMIN)) {
            return true;
        }
        if (!hasRole(authentication, Role.ADMIN)) {
            return false;
        }
        return tenantId(authentication).filter(participant.id()::equals).isPresent();
    }

    private static boolean hasRole(Authentication authentication, Role role) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(role.authorityName()::equals);
    }

    private static Optional<String> tenantId(Authentication authentication) {
        if (authentication.getPrincipal() instanceof User user) {
            return Optional.ofNullable(user.getTenantId());
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
            return Optional.ofNullable(
                    jwtAuthentication.getToken().getClaimAsString(JwtService.TENANT_ID_CLAIM));
        }
        return Optional.empty();
    }
}
