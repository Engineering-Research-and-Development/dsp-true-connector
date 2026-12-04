package it.eng.dcp.common.security;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Administration users of the standalone default security chains ({@code dcp.admin.*}).
 *
 * <p>The users authenticate with HTTP Basic on the administration endpoints. No user is configured by
 * default, so every administration request is denied until one is added. A host with its own security
 * ignores these properties.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "dcp.admin")
public class DcpAdminProperties {

    /** Users allowed to authenticate on the administration endpoints. */
    private List<AdminUser> users = new ArrayList<>();

    /**
     * One administration user ({@code dcp.admin.users[n].*}).
     *
     * <p>The password is a {@code DelegatingPasswordEncoder} value, for example {@code {bcrypt}$2a$10$...}.
     * This class deliberately has no {@code toString()} so the password hash never reaches a log.
     */
    @Getter
    @Setter
    public static class AdminUser {

        /** User name. */
        private String username;

        /** Encoded password, in {@code DelegatingPasswordEncoder} format. */
        private String password;

        /** Granted authorities, for example {@code DCP_ISSUER_ADMIN} or {@code DCP_HOLDER_ADMIN}. */
        private List<String> authorities = Collections.emptyList();
    }
}
