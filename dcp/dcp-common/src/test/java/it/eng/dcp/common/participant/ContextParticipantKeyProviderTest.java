package it.eng.dcp.common.participant;

import com.nimbusds.jose.jwk.ECKey;
import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.service.KeyMetadataService;
import it.eng.dcp.common.service.KeyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContextParticipantKeyProviderTest {

    private static final Duration GRACE_PERIOD = Duration.ofHours(2);
    private static final String KEYSTORE_PATH = "shared.p12";
    private static final String PASSWORD = "test-password";

    @Mock
    private KeyService keyService;
    @Mock
    private KeyMetadataService keyMetadataService;

    private DidDocumentConfig baseConfig;
    private DcpProperties properties;
    private ContextParticipantKeyProvider provider;
    private ParticipantContext participantA;
    private ParticipantContext participantB;

    @BeforeEach
    void setUp() {
        baseConfig = DidDocumentConfig.builder()
                .did("did:web:example.com")
                .keystorePath(KEYSTORE_PATH)
                .keystorePassword(PASSWORD)
                .keystoreAlias("connector")
                .build();
        properties = new DcpProperties();
        properties.setKeyGracePeriod(GRACE_PERIOD);
        provider = new ContextParticipantKeyProvider(keyService, keyMetadataService, baseConfig, properties);
        participantA = participant("tenant-a", "tenant-a-key");
        participantB = participant("tenant-b", "tenant-b-key");
    }

    @Test
    @DisplayName("each participant uses its DID, key reference, and metadata scope")
    void activeSigningKeyUsesParticipantContext() throws Exception {
        KeyPair keyPair = newKeyPair();
        ECKey signingKey = mock(ECKey.class);
        when(keyService.loadOrCreateKeyPair(any(DidDocumentConfig.class), anyString())).thenReturn(keyPair);
        when(keyService.getSigningJwk(any(DidDocumentConfig.class), same(keyPair))).thenReturn(signingKey);

        assertSame(signingKey, provider.activeSigningKey(participantA));
        assertSame(signingKey, provider.activeSigningKey(participantB));

        ArgumentCaptor<DidDocumentConfig> configs = ArgumentCaptor.forClass(DidDocumentConfig.class);
        ArgumentCaptor<String> participantIds = ArgumentCaptor.forClass(String.class);
        verify(keyService, times(2)).loadOrCreateKeyPair(configs.capture(), participantIds.capture());
        assertEquals(List.of("tenant-a", "tenant-b"), participantIds.getAllValues());
        assertEquals("did:web:example.com:tenant-a", configs.getAllValues().get(0).getDid());
        assertEquals("tenant-a-key", configs.getAllValues().get(0).getKeystoreAlias());
        assertEquals("did:web:example.com:tenant-b", configs.getAllValues().get(1).getDid());
        assertEquals("tenant-b-key", configs.getAllValues().get(1).getKeystoreAlias());
        configs.getAllValues().forEach(config -> {
            assertEquals(KEYSTORE_PATH, config.getKeystorePath());
            assertEquals(PASSWORD, config.getKeystorePassword());
        });
    }

    @Test
    @DisplayName("disabled and null participants are rejected before key access")
    void unavailableParticipantIsRejected() {
        ParticipantContext disabled = new ParticipantContext(
                "tenant-disabled", "did:web:example.com:tenant-disabled",
                new SigningKeyReference(KEYSTORE_PATH, "disabled-key"),
                List.of(), Map.of(), null, ParticipantState.DISABLED);

        assertThrows(IllegalArgumentException.class, () -> provider.activeSigningKey(null));
        assertThrows(IllegalArgumentException.class, () -> provider.activeSigningKey(disabled));
        assertThrows(IllegalArgumentException.class, () -> provider.publishedKeys(disabled));
        assertThrows(IllegalArgumentException.class, () -> provider.rotate(disabled));
        verifyNoInteractions(keyService, keyMetadataService);
    }

    @Test
    @DisplayName("published keys are participant-scoped and omit unavailable retired keys")
    void publishedKeysAreScopedAndSkipUnavailableRetiredKeys() throws Exception {
        KeyPair active = newKeyPair();
        KeyPair retired = newKeyPair();
        KeyMetadata retiredMetadata = metadata("tenant-a", "old-key");
        KeyMetadata missingMetadata = metadata("tenant-a", "missing-key");
        when(keyService.loadOrCreateKeyPair(any(DidDocumentConfig.class), eq("tenant-a"))).thenReturn(active);
        when(keyMetadataService.getRecentlyRetiredKeys("tenant-a", GRACE_PERIOD))
                .thenReturn(List.of(retiredMetadata, missingMetadata));
        when(keyService.loadKeyPair(any(DidDocumentConfig.class), eq("old-key"))).thenReturn(retired);
        when(keyService.loadKeyPair(any(DidDocumentConfig.class), eq("missing-key")))
                .thenThrow(new IllegalStateException("keystore entry is missing"));
        when(keyService.getKidFromPublicKey(any(DidDocumentConfig.class), same(active))).thenReturn("active-kid");
        when(keyService.getKidFromPublicKey(any(DidDocumentConfig.class), same(retired))).thenReturn("retired-kid");
        when(keyService.convertPublicKeyToJWK(any(DidDocumentConfig.class), same(active)))
                .thenReturn(Map.of("kid", "active"));
        when(keyService.convertPublicKeyToJWK(any(DidDocumentConfig.class), same(retired)))
                .thenReturn(Map.of("kid", "retired"));

        List<ParticipantKeyProvider.PublishedKey> keys = provider.publishedKeys(participantA);

        assertEquals(2, keys.size());
        assertEquals("active-kid", keys.get(0).kid());
        assertTrue(keys.get(0).active());
        assertEquals("retired-kid", keys.get(1).kid());
        assertFalse(keys.get(1).active());
        verify(keyMetadataService).getRecentlyRetiredKeys("tenant-a", GRACE_PERIOD);
        verify(keyService, never()).loadOrCreateKeyPair(
                any(DidDocumentConfig.class), eq("tenant-b"));
    }

    @Test
    @DisplayName("rotation uses the participant's key reference and metadata scope")
    void rotateUsesParticipantContext() {
        when(keyService.rotateKeyAndUpdateMetadata(any(DidDocumentConfig.class), eq("tenant-a")))
                .thenReturn("tenant-a-key-rotated");

        assertEquals("tenant-a-key-rotated", provider.rotate(participantA));

        ArgumentCaptor<DidDocumentConfig> config = ArgumentCaptor.forClass(DidDocumentConfig.class);
        verify(keyService).rotateKeyAndUpdateMetadata(config.capture(), eq("tenant-a"));
        assertEquals(participantA.did(), config.getValue().getDid());
        assertEquals(participantA.signingKey().alias(), config.getValue().getKeystoreAlias());
        assertEquals(KEYSTORE_PATH, config.getValue().getKeystorePath());
    }

    private static ParticipantContext participant(String id, String alias) {
        return new ParticipantContext(id, "did:web:example.com:" + id,
                new SigningKeyReference(KEYSTORE_PATH, alias), List.of(), Map.of(), null,
                ParticipantState.ENABLED);
    }

    private static KeyMetadata metadata(String participantId, String alias) {
        return KeyMetadata.Builder.newInstance()
                .participantContextId(participantId)
                .alias(alias)
                .createdAt(Instant.now().minusSeconds(60))
                .active(false)
                .archived(true)
                .archivedAt(Instant.now().minusSeconds(30))
                .build();
    }

    private static KeyPair newKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        return generator.generateKeyPair();
    }
}
