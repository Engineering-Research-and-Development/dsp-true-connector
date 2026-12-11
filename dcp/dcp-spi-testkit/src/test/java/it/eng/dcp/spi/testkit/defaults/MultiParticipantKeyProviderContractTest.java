package it.eng.dcp.spi.testkit.defaults;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.spi.testkit.ParticipantKeyProviderContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

/**
 * Runs the key provider contract against the common context provider with two aliases in one keystore.
 */
class MultiParticipantKeyProviderContractTest extends ParticipantKeyProviderContractTest {

    @TempDir
    Path keystoreDirectory;

    private ContextKeyProviderFixture fixture;

    @BeforeEach
    void setUp() throws Exception {
        fixture = ContextKeyProviderFixture.create(keystoreDirectory);
    }

    @Override
    protected ParticipantKeyProvider keyProvider() {
        return fixture.keyProvider();
    }

    @Override
    protected ParticipantContext participantA() {
        return fixture.participantA();
    }

    @Override
    protected ParticipantContext participantB() {
        return fixture.participantB();
    }

    @Override
    protected boolean supportsMultipleParticipants() {
        return true;
    }

    @Override
    protected void expireKeyGracePeriod() {
        fixture.expireGracePeriod();
    }
}
