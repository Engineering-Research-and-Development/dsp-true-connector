package it.eng.dcp.issuer.integration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import it.eng.dcp.common.audit.DcpAuditEvent;
import org.bson.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestPropertySource(properties = {
        "spring.data.mongodb.database=participant_migration_it",
        "dcp.audit.collection-name=shared_test_audit"
})
class ParticipantContextMigrationIT extends BaseIssuerIntegrationTest {

    private static final List<String> COLLECTIONS = List.of(
            "credential_requests", "key_metadata", "dcp_audit_events",
            "verifiable_credentials", "credential_status_records", "status_lists");

    static {
        try (MongoClient client = MongoClients.create(mongoDBContainer.getReplicaSetUrl())) {
            for (String collection : COLLECTIONS) {
                var documents = client.getDatabase("participant_migration_it").getCollection(collection);
                documents.insertOne(new Document("_id", "legacy"));
                documents.insertOne(new Document("_id", "existing").append("participantContextId", "participant-a"));
                documents.insertOne(new Document("_id", "explicit-null").append("participantContextId", null));
            }
            var sharedAudit = client.getDatabase("participant_migration_it").getCollection("shared_test_audit");
            sharedAudit.insertOne(new Document("_id", "dcp").append("_class", DcpAuditEvent.class.getName()));
            sharedAudit.insertOne(new Document("_id", "other").append("_class", "other.AuditEvent"));
        }
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ConfigurableApplicationContext context;

    @Test
    @DisplayName("Startup migration preserves scoped documents and is idempotent")
    void migratesLegacyRecordsOnStartup() {
        assertMigrated();
        context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO));
        assertMigrated();
    }

    private void assertMigrated() {
        for (String name : COLLECTIONS) {
            var collection = mongoTemplate.getCollection(name);
            assertEquals("default", collection.find(new Document("_id", "legacy"))
                    .first().getString("participantContextId"), name);
            assertEquals("participant-a", collection.find(new Document("_id", "existing"))
                    .first().getString("participantContextId"), name);
            assertNull(collection.find(new Document("_id", "explicit-null")).first().get("participantContextId"), name);
            assertTrue(collection.listIndexes().into(new ArrayList<>()).stream()
                    .anyMatch(index -> ((Document) index.get("key")).keySet().iterator().next()
                            .equals("participantContextId")), name);
        }
        var sharedAudit = mongoTemplate.getCollection("shared_test_audit");
        assertEquals("default", sharedAudit.find(new Document("_id", "dcp")).first().getString("participantContextId"));
        assertFalse(sharedAudit.find(new Document("_id", "other")).first().containsKey("participantContextId"));
    }
}
