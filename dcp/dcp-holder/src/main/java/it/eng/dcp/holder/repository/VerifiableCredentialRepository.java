package it.eng.dcp.holder.repository;

import it.eng.dcp.holder.model.VerifiableCredential;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Collection;
import java.util.List;

public interface VerifiableCredentialRepository extends MongoRepository<VerifiableCredential, String> {

    /**
     * Finds the credentials of one holder with any of the given types.
     *
     * @param participantContextId the owning participant
     * @param holderDids the written forms of the DID of the holder that owns the credentials
     * @param types the credential types
     * @return the matching credentials of the holder
     */
    List<VerifiableCredential> findByParticipantContextIdAndHolderDidInAndCredentialTypeIn(
            String participantContextId, Collection<String> holderDids, List<String> types);

    /**
     * Finds the credentials of one holder with any of the given IDs.
     *
     * @param participantContextId the owning participant
     * @param holderDids the written forms of the DID of the holder that owns the credentials
     * @param ids the credential IDs
     * @return the matching credentials of the holder
     */
    List<VerifiableCredential> findByParticipantContextIdAndHolderDidInAndIdIn(
            String participantContextId, Collection<String> holderDids, List<String> ids);

}
