package it.eng.dcp.issuer;

import it.eng.dcp.common.migration.ParticipantContextMigration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Basic test to verify that the Spring Boot application context loads successfully.
 */
@SpringBootTest
@TestPropertySource(locations = "classpath:application.properties")
class IssuerApplicationTests {

    @MockitoBean
    private ParticipantContextMigration participantContextMigration;

    /**
     * Test that verifies the Spring application context loads without errors.
     */
    @Test
    void contextLoads() {
        // This test verifies that the Spring application context loads without errors
    }
}

