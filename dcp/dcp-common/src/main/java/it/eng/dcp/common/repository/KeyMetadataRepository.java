package it.eng.dcp.common.repository;

import it.eng.dcp.common.model.KeyMetadata;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface KeyMetadataRepository extends MongoRepository<KeyMetadata, String> {

    Optional<KeyMetadata> findByParticipantContextIdAndActiveTrue(String participantContextId);

    Optional<KeyMetadata> findByParticipantContextIdAndAlias(String participantContextId, String alias);

    List<KeyMetadata> findByParticipantContextIdAndArchivedTrue(String participantContextId);
}

