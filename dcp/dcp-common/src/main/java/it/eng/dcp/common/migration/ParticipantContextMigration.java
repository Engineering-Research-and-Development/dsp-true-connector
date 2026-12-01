package it.eng.dcp.common.migration;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import it.eng.dcp.common.audit.DcpAuditEvent;
import it.eng.dcp.common.audit.DcpAuditProperties;
import it.eng.dcp.common.participant.ParticipantContext;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Migrates legacy DCP records and creates participant-leading indexes at startup.
 */
@Component
public class ParticipantContextMigration {

    private static final String PARTICIPANT = "participantContextId";
    private final MongoTemplate mongoTemplate;
    private final DcpAuditProperties auditProperties;

    /**
     * Creates the migration.
     *
     * @param mongoTemplate the MongoDB access
     * @param auditProperties the audit collection configuration
     */
    public ParticipantContextMigration(MongoTemplate mongoTemplate, DcpAuditProperties auditProperties) {
        this.mongoTemplate = mongoTemplate;
        this.auditProperties = auditProperties;
    }

    /**
     * Adds the default participant to legacy records and creates query indexes.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void migrate() {
        migrateCollection("credential_requests", Filters.exists(PARTICIPANT, false),
                List.of(Indexes.ascending(PARTICIPANT, "issuerPid"),
                        Indexes.ascending(PARTICIPANT, "holderPid")));
        migrateCollection("key_metadata", Filters.exists(PARTICIPANT, false),
                List.of(Indexes.ascending(PARTICIPANT, "active"),
                        Indexes.ascending(PARTICIPANT, "alias"),
                        Indexes.ascending(PARTICIPANT, "archived")));
        migrateCollection("verifiable_credentials", Filters.exists(PARTICIPANT, false),
                List.of(Indexes.ascending(PARTICIPANT, "holderDid", "credentialType"),
                        Indexes.ascending(PARTICIPANT, "holderDid", "_id")));
        migrateCollection("credential_status_records", Filters.exists(PARTICIPANT, false),
                List.of(Indexes.ascending(PARTICIPANT, "requestId")));
        migrateCollection("status_lists", Filters.exists(PARTICIPANT, false),
                List.of(Indexes.ascending(PARTICIPANT, "_id"),
                        Indexes.ascending(PARTICIPANT, "issuerDid", "statusPurpose", "profile", "createdAt")));
        migrateCollection(DcpAuditEvent.DEFAULT_COLLECTION, Filters.exists(PARTICIPANT, false),
                List.of(Indexes.ascending(PARTICIPANT, "timestamp")));

        String auditCollection = auditProperties.getCollectionName();
        if (!DcpAuditEvent.DEFAULT_COLLECTION.equals(auditCollection)) {
            Bson legacyDcpEvent = Filters.and(Filters.exists(PARTICIPANT, false),
                    Filters.eq("_class", DcpAuditEvent.class.getName()));
            migrateCollection(auditCollection, legacyDcpEvent, List.of(Indexes.ascending(PARTICIPANT, "timestamp")));
        }
    }

    private void migrateCollection(String name, Bson filter, List<Bson> indexes) {
        MongoCollection<Document> collection = mongoTemplate.getCollection(name);
        collection.updateMany(filter, Updates.set(PARTICIPANT, ParticipantContext.DEFAULT_ID));
        indexes.forEach(collection::createIndex);
    }
}
