package it.eng.dcp.common.repository;

import it.eng.dcp.common.model.CredentialRequest;

/**
 * Writes credential requests within an explicit participant context.
 */
public interface CredentialRequestWriter {

    /**
     * Saves a request without replacing a document owned by another participant.
     *
     * @param participantContextId the participant context ID
     * @param request the request to save
     * @return the saved request
     * @throws IllegalArgumentException if the request belongs to a different participant
     */
    CredentialRequest saveForParticipant(String participantContextId, CredentialRequest request);
}
