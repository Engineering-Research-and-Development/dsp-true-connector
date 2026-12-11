package it.eng.dcp.common.service;

import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.repository.KeyMetadataRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KeyMetadataServiceTest {

    private static final String PARTICIPANT_ID = "default";

    private KeyMetadataRepository repository;
    private KeyMetadataService service;

    @BeforeEach
    void setUp() {
        repository = mock(KeyMetadataRepository.class);
        service = new KeyMetadataService(repository);
    }

    @Test
    @DisplayName("saveNewKeyMetadata deactivates previous active key and saves new active key")
    void saveNewKeyMetadata_deactivatesPreviousAndSavesNew() {
        KeyMetadata previous = KeyMetadata.Builder.newInstance()
                .participantContextId(PARTICIPANT_ID)
                .alias("old")
                .createdAt(Instant.now().minusSeconds(3600))
                .active(true)
                .archived(false)
                .build();

        when(repository.findByParticipantContextIdAndActiveTrue(PARTICIPANT_ID)).thenReturn(Optional.of(previous));
        when(repository.save(any(KeyMetadata.class))).thenAnswer(invocation -> invocation.getArgument(0));

        KeyMetadata result = service.saveNewKeyMetadata(PARTICIPANT_ID, "newAlias");

        assertEquals("newAlias", result.getAlias());
        assertTrue(result.isActive());
        assertNotNull(result.getCreatedAt());

        ArgumentCaptor<KeyMetadata> captor = ArgumentCaptor.forClass(KeyMetadata.class);
        verify(repository, times(2)).save(captor.capture());
        List<KeyMetadata> saved = captor.getAllValues();
        KeyMetadata archivedSaved = saved.get(0);
        KeyMetadata newSaved = saved.get(1);

        // archived record should keep the same id as previous
        assertEquals(previous.getId(), archivedSaved.getId());
        assertFalse(archivedSaved.isActive());
        assertTrue(archivedSaved.isArchived());
        assertNotNull(archivedSaved.getArchivedAt());

        // new record should have a different id and be active
        assertNotEquals(archivedSaved.getId(), newSaved.getId());
        assertEquals("newAlias", newSaved.getAlias());
        assertTrue(newSaved.isActive());
        assertFalse(newSaved.isArchived());
    }

    @Test
    @DisplayName("saveNewKeyMetadata saves new key as active when no previous active key exists")
    void saveNewKeyMetadata_noPreviousActiveKey() {
        when(repository.findByParticipantContextIdAndActiveTrue(PARTICIPANT_ID)).thenReturn(Optional.empty());
        when(repository.save(any(KeyMetadata.class))).thenAnswer(invocation -> invocation.getArgument(0));

        KeyMetadata result = service.saveNewKeyMetadata(PARTICIPANT_ID, "alias1");

        assertEquals("alias1", result.getAlias());
        assertTrue(result.isActive());
        assertNotNull(result.getCreatedAt());
        verify(repository, times(1)).save(any(KeyMetadata.class));
    }

    @Test
    @DisplayName("getActiveKeyMetadata returns active key if present")
    void getActiveKeyMetadata_returnsActive() {
        KeyMetadata meta = KeyMetadata.Builder.newInstance().participantContextId(PARTICIPANT_ID).alias("a").active(true).build();
        when(repository.findByParticipantContextIdAndActiveTrue(PARTICIPANT_ID)).thenReturn(Optional.of(meta));
        Optional<KeyMetadata> result = service.getActiveKeyMetadata(PARTICIPANT_ID);
        assertTrue(result.isPresent());
        assertSame(meta, result.get());
    }

    @Test
    @DisplayName("getActiveKeyMetadata returns empty if no active key")
    void getActiveKeyMetadata_returnsEmpty() {
        when(repository.findByParticipantContextIdAndActiveTrue(PARTICIPANT_ID)).thenReturn(Optional.empty());
        Optional<KeyMetadata> result = service.getActiveKeyMetadata(PARTICIPANT_ID);
        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("getKeyMetadataByAlias returns key if found")
    void getKeyMetadataByAlias_found() {
        KeyMetadata meta = KeyMetadata.Builder.newInstance().participantContextId(PARTICIPANT_ID).alias("aliasX").build();
        when(repository.findByParticipantContextIdAndAlias(PARTICIPANT_ID, "aliasX")).thenReturn(Optional.of(meta));
        Optional<KeyMetadata> result = service.getKeyMetadataByAlias(PARTICIPANT_ID, "aliasX");
        assertTrue(result.isPresent());
        assertSame(meta, result.get());
    }

    @Test
    @DisplayName("getKeyMetadataByAlias returns empty if not found")
    void getKeyMetadataByAlias_notFound() {
        when(repository.findByParticipantContextIdAndAlias(PARTICIPANT_ID, "aliasY")).thenReturn(Optional.empty());
        Optional<KeyMetadata> result = service.getKeyMetadataByAlias(PARTICIPANT_ID, "aliasY");
        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("getRecentlyRetiredKeys returns only keys archived within the grace period, most recent first")
    void getRecentlyRetiredKeys_filtersByGracePeriod() {
        KeyMetadata older = KeyMetadata.Builder.newInstance().participantContextId(PARTICIPANT_ID).alias("older").active(false).archived(true)
                .archivedAt(Instant.now().minusSeconds(600)).build();
        KeyMetadata newer = KeyMetadata.Builder.newInstance().participantContextId(PARTICIPANT_ID).alias("newer").active(false).archived(true)
                .archivedAt(Instant.now().minusSeconds(60)).build();
        KeyMetadata expired = KeyMetadata.Builder.newInstance().participantContextId(PARTICIPANT_ID).alias("expired").active(false).archived(true)
                .archivedAt(Instant.now().minusSeconds(7200)).build();
        when(repository.findByParticipantContextIdAndArchivedTrue(PARTICIPANT_ID)).thenReturn(List.of(older, expired, newer));

        List<KeyMetadata> result = service.getRecentlyRetiredKeys(PARTICIPANT_ID, java.time.Duration.ofHours(1));

        assertEquals(List.of("newer", "older"), result.stream().map(KeyMetadata::getAlias).toList());
    }

    @Test
    @DisplayName("legacy default participant keys rekey to the configured single participant")
    void migrateLegacyKeyMetadata_rekeysActiveAndGracePeriodKeys() {
        String configuredParticipantId = "Engineering-Issuer";
        Instant now = Instant.now();
        KeyMetadata legacyActive = KeyMetadata.Builder.newInstance()
                .participantContextId(PARTICIPANT_ID)
                .alias("issuer-rotated")
                .createdAt(now.minusSeconds(60))
                .active(true)
                .archived(false)
                .build();
        KeyMetadata legacyRetired = KeyMetadata.Builder.newInstance()
                .participantContextId(PARTICIPANT_ID)
                .alias("issuer-original")
                .createdAt(now.minusSeconds(3600))
                .active(false)
                .archived(true)
                .archivedAt(now.minusSeconds(30))
                .build();
        when(repository.findByParticipantContextIdAndActiveTrue(configuredParticipantId))
                .thenReturn(Optional.empty());
        when(repository.findByParticipantContextIdAndActiveTrue(PARTICIPANT_ID))
                .thenReturn(Optional.of(legacyActive));
        when(repository.findByParticipantContextIdAndArchivedTrue(PARTICIPANT_ID))
                .thenReturn(List.of(legacyRetired));
        when(repository.findByParticipantContextIdAndAlias(configuredParticipantId, "issuer-original"))
                .thenReturn(Optional.empty());
        when(repository.findByParticipantContextIdAndAlias(configuredParticipantId, "issuer-rotated"))
                .thenReturn(Optional.empty());
        when(repository.save(any(KeyMetadata.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertTrue(service.migrateLegacyKeyMetadata(PARTICIPANT_ID, configuredParticipantId, Duration.ofHours(24)));

        ArgumentCaptor<KeyMetadata> captor = ArgumentCaptor.forClass(KeyMetadata.class);
        verify(repository, times(2)).save(captor.capture());
        List<KeyMetadata> migrated = captor.getAllValues();
        KeyMetadata retired = migrated.get(0);
        KeyMetadata active = migrated.get(1);
        assertEquals(configuredParticipantId, retired.getParticipantContextId());
        assertEquals(legacyRetired.getId(), retired.getId());
        assertEquals("issuer-original", retired.getAlias());
        assertFalse(retired.isActive());
        assertTrue(retired.isArchived());
        assertEquals(legacyRetired.getArchivedAt(), retired.getArchivedAt());
        assertEquals(configuredParticipantId, active.getParticipantContextId());
        assertEquals("issuer-rotated", active.getAlias());
        assertTrue(active.isActive());
        assertFalse(active.isArchived());
        assertEquals(legacyActive.getId(), active.getId());
    }

    @Test
    @DisplayName("KeyMetadata.Builder throws when participantContextId is not set")
    void builder_requiresParticipantContextId() {
        assertThrows(jakarta.validation.ValidationException.class,
                () -> KeyMetadata.Builder.newInstance().alias("noParticipant").build());
    }
}
