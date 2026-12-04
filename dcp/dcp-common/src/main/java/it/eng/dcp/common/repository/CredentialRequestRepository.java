package it.eng.dcp.common.repository;

import it.eng.dcp.common.model.CredentialRequest;
import org.springframework.data.repository.Repository;

import java.util.Optional;

/**
 * Repository for managing CredentialRequest entities in MongoDB.
 */
public interface CredentialRequestRepository extends Repository<CredentialRequest, String>, CredentialRequestWriter {

    /**
     * Finds an issuer request within one participant context.
     *
     * @param participantContextId the participant context ID
     * @param issuerPid the issuer PID
     * @return the request if present
     */
    Optional<CredentialRequest> findByParticipantContextIdAndIssuerPid(String participantContextId, String issuerPid);

    /**
     * Finds a holder request within one participant context.
     *
     * @param participantContextId the participant context ID
     * @param holderPid the holder PID
     * @return the request if present
     */
    Optional<CredentialRequest> findByParticipantContextIdAndHolderPid(String participantContextId, String holderPid);
}

