package it.eng.dcp.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests of the administration user validation of {@link DcpAdminUsers}.
 */
class DcpAdminUsersTest {

    private static final String ADMIN_HASH =
            "{bcrypt}$2a$10$aZXjLqJPPXsBq7zSJRnID.6fAO9oPNoB.fNQf8.XMH8k43qBEOnB6";

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    @Test
    @DisplayName("No configured user gives an empty store")
    void buildAdminUserDetailsManager_noUsers_isEmpty() {
        InMemoryUserDetailsManager manager = DcpAdminUsers.buildUserDetailsManager(List.of(), passwordEncoder);

        assertFalse(manager.userExists("issuer-admin"));
    }

    @Test
    @DisplayName("Configured users are loaded with their trimmed authorities")
    void buildAdminUserDetailsManager_validUsers_loaded() {
        DcpAdminProperties.AdminUser admin = user("issuer-admin", ADMIN_HASH,
                Arrays.asList(" DCP_ISSUER_ADMIN ", "", null));
        DcpAdminProperties.AdminUser viewer = user("viewer", "{noop}viewer-password", null);

        InMemoryUserDetailsManager manager = DcpAdminUsers.buildUserDetailsManager(
                List.of(admin, viewer), passwordEncoder);

        UserDetails adminDetails = manager.loadUserByUsername("issuer-admin");
        assertEquals(List.of(DcpAuthorities.DCP_ISSUER_ADMIN),
                adminDetails.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList());
        assertTrue(passwordEncoder.matches("issuer-admin-test-password", adminDetails.getPassword()));
        assertTrue(manager.loadUserByUsername("viewer").getAuthorities().isEmpty());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("A blank username fails startup")
    void buildAdminUserDetailsManager_blankUsername_throws(String username) {
        List<DcpAdminProperties.AdminUser> users = List.of(user(username, ADMIN_HASH, List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertEquals("dcp.admin.users[0].username must not be blank", e.getMessage());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("A blank password fails startup")
    void buildAdminUserDetailsManager_blankPassword_throws(String password) {
        List<DcpAdminProperties.AdminUser> users = List.of(user("issuer-admin", password, List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertEquals("dcp.admin.users[0].password must not be blank", e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain-text-password", "{unknown}abc"})
    @DisplayName("A password outside the DelegatingPasswordEncoder format fails startup without echoing it")
    void buildAdminUserDetailsManager_passwordWithoutKnownId_throws(String password) {
        List<DcpAdminProperties.AdminUser> users = List.of(user("issuer-admin", password, List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertTrue(e.getMessage().startsWith("dcp.admin.users[0].password must be in DelegatingPasswordEncoder format"));
        assertFalse(e.getMessage().contains(password));
    }

    @ParameterizedTest
    @ValueSource(strings = {" issuer-admin", "issuer-admin "})
    @DisplayName("A username with surrounding whitespace fails startup")
    void buildAdminUserDetailsManager_usernameWithWhitespace_throws(String username) {
        List<DcpAdminProperties.AdminUser> users = List.of(user(username, ADMIN_HASH, List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertEquals("dcp.admin.users[0].username must not start or end with whitespace", e.getMessage());
    }

    @Test
    @DisplayName("A password with surrounding whitespace fails startup")
    void buildAdminUserDetailsManager_passwordWithWhitespace_throws() {
        List<DcpAdminProperties.AdminUser> users = List.of(user("issuer-admin", ADMIN_HASH + " ", List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertEquals("dcp.admin.users[0].password must not start or end with whitespace", e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{bcrypt}0.6fAO9oPNoB", "{bcrypt}a$10$aZXjLqJPPXsBq7zSJRnID.6fAO9oPNoB.fNQf8.XMH8k43qBEOnB6"})
    @DisplayName("A malformed bcrypt hash (for example with Compose-eaten $ signs) fails startup")
    void buildAdminUserDetailsManager_malformedBcrypt_throws(String password) {
        List<DcpAdminProperties.AdminUser> users = List.of(user("issuer-admin", password, List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertTrue(e.getMessage().startsWith("dcp.admin.users[0].password is not a valid bcrypt hash"));
        assertFalse(e.getMessage().contains(password));
    }

    @Test
    @DisplayName("A weak legacy encoding is accepted at startup")
    void buildAdminUserDetailsManager_weakEncoding_loaded() {
        List<DcpAdminProperties.AdminUser> users = List.of(
                user("issuer-admin", "{MD5}5f4dcc3b5aa765d61d8327deb882cf99", List.of("DCP_ISSUER_ADMIN")));

        InMemoryUserDetailsManager manager = DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder);

        assertTrue(manager.userExists("issuer-admin"));
    }

    @Test
    @DisplayName("A repeated username (ignoring case) fails startup")
    void buildAdminUserDetailsManager_duplicateUsername_throws() {
        List<DcpAdminProperties.AdminUser> users = List.of(
                user("issuer-admin", ADMIN_HASH, List.of()),
                user("Issuer-Admin", ADMIN_HASH, List.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
        assertTrue(e.getMessage().startsWith("dcp.admin.users[1].username is a duplicate"));
    }

    @Test
    @DisplayName("A null user entry fails startup")
    void buildAdminUserDetailsManager_nullEntry_throws() {
        List<DcpAdminProperties.AdminUser> users = Arrays.asList((DcpAdminProperties.AdminUser) null);

        assertThrows(IllegalStateException.class,
                () -> DcpAdminUsers.buildUserDetailsManager(users, passwordEncoder));
    }

    private static DcpAdminProperties.AdminUser user(String username, String password, List<String> authorities) {
        DcpAdminProperties.AdminUser user = new DcpAdminProperties.AdminUser();
        user.setUsername(username);
        user.setPassword(password);
        user.setAuthorities(authorities);
        return user;
    }
}
