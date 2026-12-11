package it.eng.dcp.spi.testkit.defaults;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.participant.ContextParticipantKeyProvider;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.repository.KeyMetadataRepository;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.util.SelfSignedCertGenerator;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Two participants backed by distinct aliases in one real PKCS12 keystore and scoped in-memory metadata.
 */
final class ContextKeyProviderFixture {

    private static final String PASSWORD = "password";
    private static final Duration GRACE_PERIOD = Duration.ofHours(1);

    private final ParticipantKeyProvider keyProvider;
    private final ParticipantContext participantA;
    private final ParticipantContext participantB;
    private final List<KeyMetadata> metadata;

    private ContextKeyProviderFixture(ParticipantKeyProvider keyProvider, ParticipantContext participantA,
                                      ParticipantContext participantB, List<KeyMetadata> metadata) {
        this.keyProvider = keyProvider;
        this.participantA = participantA;
        this.participantB = participantB;
        this.metadata = metadata;
    }

    static ContextKeyProviderFixture create(Path directory) throws Exception {
        Path keystore = directory.resolve("participants.p12");
        writeKeystore(keystore, List.of("tenant-a-key", "tenant-b-key"));

        List<KeyMetadata> metadata = new ArrayList<>();
        KeyMetadataService metadataService = new KeyMetadataService(inMemoryRepository(metadata));
        KeyService keyService = new KeyService(metadataService, mock(DcpAuditEventPublisher.class));
        DidDocumentConfig config = DidDocumentConfig.builder()
                .did("did:web:example.com")
                .keystorePath(keystore.toString())
                .keystorePassword(PASSWORD)
                .keystoreAlias("participants")
                .serviceEntries(List.of())
                .build();
        DcpProperties properties = new DcpProperties();
        properties.setKeyGracePeriod(GRACE_PERIOD);
        metadataService.saveNewKeyMetadata("tenant-a", "tenant-a-key");
        metadataService.saveNewKeyMetadata("tenant-b", "tenant-b-key");

        return new ContextKeyProviderFixture(
                new ContextParticipantKeyProvider(keyService, metadataService, config, properties),
                participant("tenant-a", "did:web:example.com:tenant-a", keystore, "tenant-a-key"),
                participant("tenant-b", "did:web:example.com:tenant-b", keystore, "tenant-b-key"),
                metadata);
    }

    ParticipantKeyProvider keyProvider() {
        return keyProvider;
    }

    ParticipantContext participantA() {
        return participantA;
    }

    ParticipantContext participantB() {
        return participantB;
    }

    void expireGracePeriod() {
        metadata.replaceAll(meta -> meta.isArchived() ? expire(meta) : meta);
    }

    private static ParticipantContext participant(String id, String did, Path keystore, String alias) {
        return new ParticipantContext(id, did, new SigningKeyReference(keystore.toString(), alias),
                List.of(), Map.of(), null, ParticipantState.ENABLED);
    }

    private static KeyMetadata expire(KeyMetadata metadata) {
        return KeyMetadata.Builder.newInstance().id(metadata.getId())
                .participantContextId(metadata.getParticipantContextId()).alias(metadata.getAlias())
                .createdAt(metadata.getCreatedAt()).active(false).archived(true)
                .archivedAt(metadata.getArchivedAt().minus(GRACE_PERIOD.multipliedBy(2))).build();
    }

    private static void writeKeystore(Path keystore, List<String> aliases) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        for (String alias : aliases) {
            KeyPair keyPair = generator.generateKeyPair();
            Certificate[] certificate = {SelfSignedCertGenerator.generate("CN=" + alias, keyPair)};
            store.setKeyEntry(alias, keyPair.getPrivate(), PASSWORD.toCharArray(), certificate);
        }
        try (OutputStream out = Files.newOutputStream(keystore)) {
            store.store(out, PASSWORD.toCharArray());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot write the test keystore", e);
        }
    }

    private static KeyMetadataRepository inMemoryRepository(List<KeyMetadata> store) {
        KeyMetadataRepository repository = mock(KeyMetadataRepository.class);
        when(repository.save(any(KeyMetadata.class))).thenAnswer(invocation -> {
            KeyMetadata saved = invocation.getArgument(0);
            store.removeIf(existing -> existing.getId().equals(saved.getId()));
            store.add(saved);
            return saved;
        });
        when(repository.findByParticipantContextIdAndActiveTrue(anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            return store.stream()
                    .filter(meta -> participantId.equals(meta.getParticipantContextId()) && meta.isActive())
                    .findFirst();
        });
        when(repository.findByParticipantContextIdAndAlias(anyString(), anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            String alias = invocation.getArgument(1);
            return store.stream()
                    .filter(meta -> participantId.equals(meta.getParticipantContextId())
                            && alias.equals(meta.getAlias()))
                    .findFirst();
        });
        when(repository.findByParticipantContextIdAndArchivedTrue(anyString())).thenAnswer(invocation -> {
            String participantId = invocation.getArgument(0);
            return store.stream()
                    .filter(meta -> participantId.equals(meta.getParticipantContextId()) && meta.isArchived())
                    .toList();
        });
        return repository;
    }
}
