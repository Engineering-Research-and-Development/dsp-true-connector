package it.eng.connector.dcp;

import it.eng.connector.model.Role;
import it.eng.connector.model.User;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the connector's tenant-bound participant administration authorization.
 */
class TenantParticipantAdminAuthorizationTest {

    private final TenantParticipantAdminAuthorization authorization = new TenantParticipantAdminAuthorization();
    private final ParticipantContext tenantA = participant("tenant-a");
    private final ParticipantContext tenantB = participant("tenant-b");

    @Test
    @DisplayName("a tenant admin may administer only its own participant")
    void tenantAdminIsBoundToOwnTenant() {
        Authentication ownTenantAdmin = authentication(user("tenant-a", Role.ADMIN));
        Authentication otherTenantAdmin = authentication(user("tenant-b", Role.ADMIN));

        assertTrue(authorization.isAllowed(ownTenantAdmin, tenantA));
        assertFalse(authorization.isAllowed(otherTenantAdmin, tenantA));
    }

    @Test
    @DisplayName("a Keycloak tenant admin is bound by the tenant_id claim")
    void jwtTenantAdminIsBoundByTenantClaim() {
        Authentication tenantAdmin = jwtAuthentication("tenant-a", Role.ADMIN);

        assertTrue(authorization.isAllowed(tenantAdmin, tenantA));
        assertFalse(authorization.isAllowed(tenantAdmin, tenantB));
    }

    @Test
    @DisplayName("a super-admin cannot administer any participant")
    void superAdminIsDenied() {
        Authentication superAdmin = authentication(user(null, Role.SUPER_ADMIN));

        assertFalse(authorization.isAllowed(superAdmin, tenantA));
        assertFalse(authorization.isAllowed(superAdmin, tenantB));
    }

    @Test
    @DisplayName("a principal with both admin roles is denied")
    void superAdminWithAdminAuthorityIsDenied() {
        Authentication adminAndSuperAdmin = new UsernamePasswordAuthenticationToken(
                "admin", "credentials", List.of(
                        new SimpleGrantedAuthority(Role.ADMIN.authorityName()),
                        new SimpleGrantedAuthority(Role.SUPER_ADMIN.authorityName())));

        assertFalse(authorization.isAllowed(adminAndSuperAdmin, tenantA));
    }

    @Test
    @DisplayName("unauthenticated and non-admin principals are denied")
    void unauthenticatedAndNonAdminPrincipalsAreDenied() {
        Authentication unauthenticated = new UsernamePasswordAuthenticationToken("admin", "credentials");
        Authentication nonAdmin = new UsernamePasswordAuthenticationToken(
                "user", "credentials", List.of(new SimpleGrantedAuthority(Role.USER.authorityName())));
        Authentication adminWithoutTenant = new UsernamePasswordAuthenticationToken(
                "admin", "credentials", List.of(new SimpleGrantedAuthority(Role.ADMIN.authorityName())));

        assertFalse(authorization.isAllowed(unauthenticated, tenantA));
        assertFalse(authorization.isAllowed(nonAdmin, tenantA));
        assertFalse(authorization.isAllowed(adminWithoutTenant, tenantA));
        assertFalse(authorization.isAllowed(null, tenantA));
    }

    private static Authentication authentication(User user) {
        return new UsernamePasswordAuthenticationToken(user, "credentials", user.getAuthorities());
    }

    private static Authentication jwtAuthentication(String tenantId, Role role) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .claim("sub", "admin");
        if (tenantId != null) {
            builder.claim("tenant_id", tenantId);
        }
        Jwt jwt = builder.build();
        return new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority(role.authorityName())));
    }

    private static User user(String tenantId, Role role) {
        return User.builder()
                .id("admin")
                .email("admin@example.com")
                .role(role)
                .tenantId(tenantId)
                .enabled(true)
                .build();
    }

    private static ParticipantContext participant(String id) {
        return new ParticipantContext(id, "did:web:connector.example:" + id,
                new SigningKeyReference("dcp-signing.p12", "dcp-signing"),
                List.of(), Map.of(), null, ParticipantState.ENABLED);
    }
}
