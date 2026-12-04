package it.eng.dcp.service;

import it.eng.dcp.holder.model.ConsentRecord;
import it.eng.dcp.holder.service.ConsentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsentServiceTest {

    @Test
    @DisplayName("Consent records with the same ID do not overwrite another participant")
    void participantRecordsWithSameIdRemainSeparate() {
        ConsentService service = new ConsentService();
        service.save("participant-a", consent("participant-a", "did:example:alice"));
        service.save("participant-b", consent("participant-b", "did:example:bob"));

        assertTrue(service.findByHolderDid("participant-a", "did:example:alice").isPresent());
        assertTrue(service.findByHolderDid("participant-b", "did:example:bob").isPresent());
        assertFalse(service.findByHolderDid("participant-b", "did:example:alice").isPresent());
        assertFalse(service.isConsentValidFor("participant-b", "did:example:alice"));
    }

    @Test
    @DisplayName("A record cannot be saved in another participant's context")
    void mismatchedParticipantIsRejected() {
        ConsentService service = new ConsentService();
        ConsentRecord record = consent("participant-a", "did:example:alice");
        assertThrows(IllegalArgumentException.class, () -> service.save("participant-b", record));
    }

    private ConsentRecord consent(String participant, String holder) {
        return ConsentRecord.Builder.newInstance()
                .id("shared-id")
                .participantContextId(participant)
                .holderDid(holder)
                .requested(List.of("read"))
                .build();
    }
}
