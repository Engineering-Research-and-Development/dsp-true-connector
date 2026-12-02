package it.eng.dcp.common.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates the configured administration users and loads them into an in-memory store.
 *
 * <p>Passwords are never logged; only the property path and the user name are.
 */
@Slf4j
public final class DcpAdminUsers {

    private static final String NOOP_PREFIX = "{noop}";

    private static final String BCRYPT_PREFIX = "{bcrypt}";

    /** Encoded form accepted by {@code BCryptPasswordEncoder}. */
    private static final Pattern BCRYPT_HASH = Pattern.compile("\\A\\$2[aby]?\\$\\d\\d\\$[./0-9A-Za-z]{53}\\z");

    /** {@code DelegatingPasswordEncoder} ids that are plain text or weak legacy hashes. */
    private static final List<String> WEAK_PASSWORD_IDS =
            List.of(NOOP_PREFIX, "{MD4}", "{MD5}", "{SHA-1}", "{SHA-256}", "{sha256}", "{ldap}");

    private static final String PASSWORD_PROBE = "dcp-admin-password-format-probe";

    private DcpAdminUsers() {
    }

    /**
     * Validates the configured administration users and loads them into an in-memory store.
     *
     * @param users           the configured users, possibly empty
     * @param passwordEncoder the delegating password encoder used to check each password format
     * @return the in-memory user store
     * @throws IllegalStateException when a user has no username or password, a username or password has
     *                               surrounding whitespace, a password is not in {@code DelegatingPasswordEncoder}
     *                               format (or is a malformed bcrypt hash), or a username is repeated
     */
    public static InMemoryUserDetailsManager buildUserDetailsManager(List<DcpAdminProperties.AdminUser> users,
                                                                     PasswordEncoder passwordEncoder) {
        List<UserDetails> userDetails = new ArrayList<>();
        Set<String> usernames = new HashSet<>();
        for (int i = 0; i < users.size(); i++) {
            DcpAdminProperties.AdminUser user = users.get(i);
            String property = "dcp.admin.users[" + i + "]";
            if (user == null || user.getUsername() == null || user.getUsername().isBlank()) {
                throw new IllegalStateException(property + ".username must not be blank");
            }
            if (!user.getUsername().equals(user.getUsername().strip())) {
                throw new IllegalStateException(property + ".username must not start or end with whitespace");
            }
            if (!usernames.add(user.getUsername().toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException(property + ".username is a duplicate: " + user.getUsername());
            }
            String password = user.getPassword();
            if (password == null || password.isBlank()) {
                throw new IllegalStateException(property + ".password must not be blank");
            }
            if (!password.equals(password.strip())) {
                throw new IllegalStateException(property + ".password must not start or end with whitespace");
            }
            requireDelegatingFormat(property, password, passwordEncoder);
            WEAK_PASSWORD_IDS.stream().filter(password::startsWith).findFirst().ifPresent(id ->
                    log.warn("{} ({}) uses the weak password encoding {}; store a hash such as {bcrypt} instead",
                            property, user.getUsername(), id));
            String[] authorities = Objects.requireNonNullElse(user.getAuthorities(), List.<String>of()).stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(authority -> !authority.isEmpty())
                    .toArray(String[]::new);
            userDetails.add(User.withUsername(user.getUsername())
                    .password(password)
                    .authorities(authorities)
                    .build());
        }
        return new InMemoryUserDetailsManager(userDetails);
    }

    private static void requireDelegatingFormat(String property, String password, PasswordEncoder passwordEncoder) {
        if (password.startsWith(BCRYPT_PREFIX)
                && !BCRYPT_HASH.matcher(password.substring(BCRYPT_PREFIX.length())).matches()) {
            throw new IllegalStateException(property + ".password is not a valid bcrypt hash "
                    + "(in Docker Compose write every $ as $$)");
        }
        try {
            passwordEncoder.matches(PASSWORD_PROBE, password);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(property + ".password must be in DelegatingPasswordEncoder format "
                    + "with a known id, for example {bcrypt}<hash>");
        }
    }
}
