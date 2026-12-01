package it.eng.dcp.model;

import it.eng.dcp.holder.model.CredentialStatusRecord;
import jakarta.validation.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class CredentialStatusRecordTest {

    @Test
    @DisplayName("A status record without a participant context is rejected")
    void missingParticipantContextIsRejected() {
        assertThrows(ValidationException.class, () -> CredentialStatusRecord.Builder.newInstance()
                .requestId("request-1")
                .build());
    }
}
