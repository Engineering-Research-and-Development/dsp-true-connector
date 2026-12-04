package it.eng.dcp.common.model;

import jakarta.validation.ValidationException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class KeyMetadataTest {

    private static final String PARTICIPANT_ID = "default";

    @Test
    void build_generatesIdAndCreatedAt_whenMissing() {
        KeyMetadata meta = KeyMetadata.Builder.newInstance()
                .participantContextId(PARTICIPANT_ID)
                .alias("alias1")
                .build();

        assertNotNull(meta.getId());
        assertTrue(meta.getId().startsWith("urn:uuid:"));
        assertNotNull(meta.getCreatedAt());
        assertFalse(meta.isActive());
        assertFalse(meta.isArchived());
    }

    @Test
    void build_throwsValidationException_whenAliasMissing() {
        assertThrows(ValidationException.class,
                () -> KeyMetadata.Builder.newInstance().participantContextId(PARTICIPANT_ID).build());
    }

    @Test
    void build_throwsValidationException_whenParticipantContextIdMissing() {
        assertThrows(ValidationException.class,
                () -> KeyMetadata.Builder.newInstance().alias("alias1").build());
    }

    @Test
    void build_setsArchivedAt_whenArchivedTrue_withoutArchivedAt() {
        KeyMetadata meta = KeyMetadata.Builder.newInstance()
                .participantContextId(PARTICIPANT_ID)
                .alias("a")
                .archived(true)
                .build();

        assertTrue(meta.isArchived());
        assertNotNull(meta.getArchivedAt());
    }

    @Test
    void build_preservesProvidedIdAndCreatedAt() {
        String id = "urn:uuid:1234";
        Instant now = Instant.parse("2020-01-01T00:00:00Z");

        KeyMetadata meta = KeyMetadata.Builder.newInstance()
                .id(id)
                .participantContextId(PARTICIPANT_ID)
                .alias("a")
                .createdAt(now)
                .build();

        assertEquals(id, meta.getId());
        assertEquals(now, meta.getCreatedAt());
    }

    @Test
    void build_keepsExplicitParticipantContextId() {
        KeyMetadata meta = KeyMetadata.Builder.newInstance()
                .alias("alias1")
                .participantContextId("other-participant")
                .build();

        assertEquals("other-participant", meta.getParticipantContextId());
    }
}
