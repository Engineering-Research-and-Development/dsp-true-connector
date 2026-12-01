package it.eng.dcp.issuer.repository;

import it.eng.dcp.common.model.ProfileId;
import it.eng.dcp.issuer.model.StatusList;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Repository for managing StatusList entities in MongoDB.
 */
@Repository
public interface StatusListRepository extends MongoRepository<StatusList, String> {

    /**
     * Finds the most recently created status list of a participant's issuer for a purpose and profile; new
     * entries are allocated from it until it is full.
     *
     * @param participantContextId the owning participant context identifier
     * @param issuerDid the issuer DID
     * @param statusPurpose the status purpose, for example {@code revocation}
     * @param profile the credential profile that selects the status list format
     * @return the newest matching status list, if any
     */
    Optional<StatusList> findFirstByParticipantContextIdAndIssuerDidAndStatusPurposeAndProfileOrderByCreatedAtDesc(
            String participantContextId, String issuerDid, String statusPurpose, ProfileId profile);

    /**
     * Finds a status list by ID, restricted to the owning participant context. Used by write paths
     * (allocation, revocation) that originate from the issuer's own authenticated context.
     *
     * <p>The public, unauthenticated serving endpoint ({@link it.eng.dcp.issuer.rest.StatusListController})
     * intentionally uses the inherited, unscoped {@link #findById(Object)} instead, since no participant
     * context is available on that anonymous request path; see {@link StatusList#getParticipantContextId()}.
     *
     * @param participantContextId the owning participant context identifier
     * @param id the list ID
     * @return the matching status list, if any
     */
    Optional<StatusList> findByParticipantContextIdAndId(String participantContextId, String id);
}
