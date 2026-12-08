package it.eng.connector.dcp;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.repository.KeyMetadataRepository;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.spi.testkit.ParticipantKeyProviderContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Runs the DCP key-provider contract against the connector's tenant-backed implementation.
 */
class TenantParticipantKeyProviderContractTest extends ParticipantKeyProviderContractTest {

    private static final String PASSWORD = "test-password";
    private static final Duration GRACE_PERIOD = Duration.ofHours(1);

    @TempDir
    Path directory;

    private List<KeyMetadata> metadata;
    private TenantParticipantKeyProvider keyProvider;
    private ParticipantContext participantA;
    private ParticipantContext participantB;

    @BeforeEach
    void setUp() {
        metadata = new ArrayList<>();
        KeyMetadataRepository repository = inMemoryRepository(metadata);
        KeyMetadataService metadataService = new KeyMetadataService(repository);
        KeyService keyService = new KeyService(metadataService, Mockito.mock(DcpAuditEventPublisher.class));
        String keystorePath = directory.resolve("connector.p12").toString();
        DidDocumentConfig config = DidDocumentConfig.builder()
                .did("did:web:connector.example")
                .keystorePath(keystorePath)
                .keystorePassword(PASSWORD)
                .keystoreAlias("connector")
                .build();
        DcpProperties properties = new DcpProperties();
        properties.setKeyGracePeriod(GRACE_PERIOD);
        keyProvider = new TenantParticipantKeyProvider(keyService, metadataService, config, properties);
        participantA = participant("tenant-a", keystorePath);
        participantB = participant("tenant-b", keystorePath);
    }

    @Override
    protected ParticipantKeyProvider keyProvider() {
        return keyProvider;
    }

    @Override
    protected ParticipantContext participantA() {
        return participantA;
    }

    @Override
    protected ParticipantContext participantB() {
        return participantB;
    }

    @Override
    protected boolean supportsMultipleParticipants() {
        return true;
    }

    @Override
    protected void expireKeyGracePeriod() {
        metadata.replaceAll(key -> key.isArchived() ? expired(key) : key);
    }

    private static ParticipantContext participant(String id, String keystorePath) {
        return new ParticipantContext(id, "did:web:connector.example:" + id,
                new SigningKeyReference(keystorePath,
                        TenantParticipantContextProvider.tenantKeyAlias("connector", id)),
                List.of(), Map.of(), null, ParticipantState.ENABLED);
    }

    private static KeyMetadata expired(KeyMetadata key) {
        return KeyMetadata.Builder.newInstance()
                .id(key.getId())
                .participantContextId(key.getParticipantContextId())
                .alias(key.getAlias())
                .createdAt(key.getCreatedAt())
                .active(false)
                .archived(true)
                .archivedAt(key.getArchivedAt().minus(GRACE_PERIOD.multipliedBy(2)))
                .build();
    }

    private static KeyMetadataRepository inMemoryRepository(List<KeyMetadata> store) {
        KeyMetadataRepository repository = Mockito.mock(KeyMetadataRepository.class);
        when(repository.save(any(KeyMetadata.class))).thenAnswer(invocation -> {
            KeyMetadata saved = invocation.getArgument(0);
            store.removeIf(existing -> existing.getId().equals(saved.getId()));
            store.add(saved);
            return saved;
        });
        when(repository.findByParticipantContextIdAndActiveTrue(anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            return store.stream()
                    .filter(key -> participantId.equals(key.getParticipantContextId()) && key.isActive())
                    .findFirst();
        });
        when(repository.findByParticipantContextIdAndAlias(anyString(), anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            String alias = invocation.getArgument(1);
            return store.stream()
                    .filter(key -> participantId.equals(key.getParticipantContextId()) && alias.equals(key.getAlias()))
                    .findFirst();
        });
        when(repository.findByParticipantContextIdAndArchivedTrue(anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            return store.stream()
                    .filter(key -> participantId.equals(key.getParticipantContextId()) && key.isArchived())
                    .toList();
        });
        return repository;
    }
}
