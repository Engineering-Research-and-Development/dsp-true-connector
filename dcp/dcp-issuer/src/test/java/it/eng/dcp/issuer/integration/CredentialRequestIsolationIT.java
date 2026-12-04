package it.eng.dcp.issuer.integration;

import it.eng.dcp.common.model.CredentialRequest;
import it.eng.dcp.common.repository.CredentialRequestRepository;
import it.eng.dcp.issuer.service.IssuerService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CredentialRequestIsolationIT extends BaseIssuerIntegrationTest {

    private static final String HOLDER = "did:example:holder";

    @Autowired
    private CredentialRequestRepository repository;

    @Autowired
    private IssuerService issuerService;

    @Test
    @DisplayName("An issuer cannot look up a request belonging to another participant")
    void issuerLookupIsRestrictedToItsParticipant() {
        CredentialRequest own = request("default");
        CredentialRequest other = request("other-participant");
        repository.saveForParticipant("default", own);
        repository.saveForParticipant("other-participant", other);

        assertTrue(issuerService.getRequestByIssuerPid(own.getIssuerPid(), HOLDER).isPresent());
        assertFalse(issuerService.getRequestByIssuerPid(other.getIssuerPid(), HOLDER).isPresent());
    }

    @Test
    @DisplayName("A foreign participant cannot overwrite a request using its MongoDB ID")
    void foreignParticipantCannotOverwriteRequest() {
        String id = "shared-" + UUID.randomUUID();
        CredentialRequest own = requestWithId("default", id);
        CredentialRequest foreign = requestWithId("other-participant", id);
        repository.saveForParticipant("default", own);

        assertThrows(DuplicateKeyException.class, () -> repository.saveForParticipant("other-participant", foreign));
        assertTrue(issuerService.getRequestByIssuerPid(own.getIssuerPid(), HOLDER).isPresent());
    }

    private CredentialRequest request(String participantId) {
        return requestWithId(participantId, "document-" + UUID.randomUUID());
    }

    private CredentialRequest requestWithId(String participantId, String id) {
        return CredentialRequest.Builder.newInstance()
                .id(id)
                .participantContextId(participantId)
                .issuerPid("req-" + UUID.randomUUID())
                .holderPid("holder-request")
                .holderDid(HOLDER)
                .credentialIds(List.of("membership"))
                .build();
    }
}
