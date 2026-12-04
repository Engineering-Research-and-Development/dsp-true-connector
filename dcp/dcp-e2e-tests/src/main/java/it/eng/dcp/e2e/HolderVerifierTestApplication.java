package it.eng.dcp.e2e;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Test application configuration for Holder+Verifier E2E tests.
 *
 * <p>This is a minimal Spring Boot application used for testing purposes.
 * It scans only holder and verifier packages to avoid bean conflicts with issuer.
 *
 * <p>Note: dcp-common beans are automatically included through holder and verifier
 * auto-configuration dependencies.
 *
 * <p>The application defines no security of its own, so the default chains of the DCP library apply: the
 * administration endpoints need HTTP Basic with the {@code DCP_HOLDER_ADMIN} authority (users from
 * {@code dcp.admin.users[n]}), the DID documents are public and the DCP protocol endpoints keep their own
 * Self-Issued ID Token checks.
 */
@SpringBootApplication
public class HolderVerifierTestApplication {

    public static void main(String[] args) {
        SpringApplication.run(HolderVerifierTestApplication.class, args);
    }
}
