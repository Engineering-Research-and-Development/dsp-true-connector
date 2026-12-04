package it.eng.connector.dcp;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import it.eng.tools.model.Tenant;
import it.eng.tools.repository.TenantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TenantParticipantIdMismatchReporterTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(TenantParticipantIdMismatchReporter.class);
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attachAppender() {
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("warns once per enabled tenant whose participantId differs from the expected DID")
    void warnsOnlyForEnabledMismatchingTenants() {
        TenantRepository repository = mock(TenantRepository.class);
        when(repository.findAll()).thenReturn(List.of(
                tenant("bad", "urn:bad", true),
                tenant("good", "did:web:host:good", true),
                tenant("off", "urn:off", false)));
        TenantParticipantIdMismatchReporter reporter = new TenantParticipantIdMismatchReporter(
                repository, id -> Optional.of("did:web:host:" + id));

        reporter.reportMismatches();

        assertEquals(1, appender.list.size());
        String message = appender.list.get(0).getFormattedMessage();
        assertTrue(message.contains("bad") && message.contains("urn:bad") && message.contains("did:web:host:bad"));
    }

    private static Tenant tenant(String id, String participantId, boolean enabled) {
        return Tenant.Builder.newInstance().id(id).name(id).participantId(participantId).enabled(enabled).build();
    }
}
