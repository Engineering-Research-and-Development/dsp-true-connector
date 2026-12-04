package it.eng.dcp.model;

import it.eng.dcp.holder.model.VerifiableCredential;
import jakarta.validation.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class VerifiableCredentialTest {

    @Test
    @DisplayName("A credential without a participant context is rejected")
    void missingParticipantContextIsRejected() {
        assertThrows(ValidationException.class, () -> VerifiableCredential.Builder.newInstance()
                .holderDid("did:web:example:holder")
                .credentialType("MembershipCredential")
                .build());
    }
}
