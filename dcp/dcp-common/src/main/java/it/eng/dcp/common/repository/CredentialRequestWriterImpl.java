package it.eng.dcp.common.repository;

import it.eng.dcp.common.model.CredentialRequest;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.Objects;

/**
 * Implements atomic participant-scoped credential request writes.
 */
public class CredentialRequestWriterImpl implements CredentialRequestWriter {

    private final MongoOperations mongoOperations;

    /**
     * Creates the writer.
     *
     * @param mongoOperations the MongoDB operations
     */
    public CredentialRequestWriterImpl(MongoOperations mongoOperations) {
        this.mongoOperations = mongoOperations;
    }

    @Override
    public CredentialRequest saveForParticipant(String participantContextId, CredentialRequest request) {
        Objects.requireNonNull(participantContextId, "participantContextId");
        Objects.requireNonNull(request, "request");
        if (!participantContextId.equals(request.getParticipantContextId())) {
            throw new IllegalArgumentException("Credential request participant context does not match");
        }
        Objects.requireNonNull(request.getId(), "request ID");
        Query query = Query.query(Criteria.where("_id").is(request.getId())
                .and("participantContextId").is(participantContextId));
        return Objects.requireNonNull(mongoOperations.findAndReplace(query, request,
                FindAndReplaceOptions.options().upsert().returnNew()));
    }
}
