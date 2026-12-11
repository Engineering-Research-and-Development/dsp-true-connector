package it.eng.dcp.issuer.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.eng.dcp.common.model.KeyMetadata;
import it.eng.dcp.common.participant.ParticipantKeyProvider;
import it.eng.dcp.common.repository.KeyMetadataRepository;
import it.eng.dcp.common.service.KeyService;
import it.eng.dcp.issuer.service.IssuerIdentity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies that the standalone Issuer rotates its one configured signing identity.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@TestPropertySource(properties = {
        "dcp.participant.id=Engineering-Issuer",
        "dcp.keystore.path=classpath:eckey-issuer.p12",
        "dcp.keystore.password=password",
        "dcp.keystore.alias=issuer",
        "dcp.admin.users[0].username=issuer-admin",
        "dcp.admin.users[0].password={bcrypt}$2a$10$aZXjLqJPPXsBq7zSJRnID.6fAO9oPNoB.fNQf8.XMH8k43qBEOnB6",
        "dcp.admin.users[0].authorities[0]=DCP_ISSUER_ADMIN",
        "spring.data.mongodb.database=issuer_key_rotation_it"
})
class KeyRotationIT {

    private static final String ORIGINAL_USER_DIR = System.getProperty("user.dir");
    private static final Path KEYSTORE_OVERLAY_DIRECTORY = createOverlayDirectory();

    @Container
    private static final MongoDBContainer MONGO_DB_CONTAINER =
            new MongoDBContainer(DockerImageName.parse("mongo:7.0.12")).withReuse(false);

    static {
        System.setProperty("user.dir", KEYSTORE_OVERLAY_DIRECTORY.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KeyMetadataRepository keyMetadataRepository;

    @Autowired
    private KeyService keyService;

    @Autowired
    private IssuerIdentity issuerIdentity;

    @Autowired
    private ParticipantKeyProvider keyProvider;

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.host", MONGO_DB_CONTAINER::getHost);
        registry.add("spring.data.mongodb.port", MONGO_DB_CONTAINER::getFirstMappedPort);
    }

    @Test
    void rotationApiUpdatesConfiguredIssuerKeyAndPublishesPreviousKeyDuringGracePeriod() throws Exception {
        assertThat(issuerIdentity.participant().id()).isEqualTo("Engineering-Issuer");
        String legacyActiveAlias = keyService.rotateKeyAndUpdateMetadata(
                "classpath:eckey-issuer.p12", "password", "issuer");
        JsonNode beforeRotation = getDidDocument();
        String oldVerificationMethodId = beforeRotation.path("verificationMethod").get(0).path("id").asText();
        KeyMetadata initialMetadata = keyMetadataRepository
                .findByParticipantContextIdAndActiveTrue("Engineering-Issuer").orElseThrow();
        assertThat(initialMetadata.getAlias()).isEqualTo(legacyActiveAlias);
        assertThat(keyMetadataRepository.findByParticipantContextIdAndActiveTrue("default")).isEmpty();
        assertThat(keyMetadataRepository.findByParticipantContextIdAndArchivedTrue("Engineering-Issuer"))
                .extracting(KeyMetadata::getAlias)
                .contains("issuer");

        String rotationResponse = mockMvc.perform(post("/api/issuer/key/rotate")
                        .with(httpBasic("issuer-admin", "issuer-admin-test-password")))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        KeyMetadata activeMetadata = keyMetadataRepository
                .findByParticipantContextIdAndActiveTrue("Engineering-Issuer").orElseThrow();

        assertThat(rotationResponse).contains(activeMetadata.getAlias());
        assertThat(activeMetadata.getAlias()).isNotEqualTo(initialMetadata.getAlias());
        assertThat(keyMetadataRepository.findByParticipantContextIdAndArchivedTrue("Engineering-Issuer"))
                .extracting(KeyMetadata::getAlias)
                .contains(initialMetadata.getAlias());

        JsonNode afterRotation = getDidDocument();
        List<String> publishedMethodIds = afterRotation.path("verificationMethod").findValuesAsText("id");
        String newVerificationMethodId = issuerIdentity.did() + "#"
                + keyProvider.activeSigningKey(issuerIdentity.participant()).getKeyID();
        assertThat(publishedMethodIds).contains(oldVerificationMethodId, newVerificationMethodId);
        assertThat(Files.isRegularFile(KEYSTORE_OVERLAY_DIRECTORY.resolve("eckey-issuer.p12"))).isTrue();
    }

    @AfterAll
    static void restoreWorkingDirectory() throws IOException {
        System.setProperty("user.dir", ORIGINAL_USER_DIR);
        Files.deleteIfExists(KEYSTORE_OVERLAY_DIRECTORY.resolve("eckey-issuer.p12"));
        Files.deleteIfExists(KEYSTORE_OVERLAY_DIRECTORY.resolve("eckey-issuer.p12.lock"));
        Files.deleteIfExists(KEYSTORE_OVERLAY_DIRECTORY);
    }

    private static Path createOverlayDirectory() {
        try {
            return Files.createTempDirectory("dcp-issuer-key-rotation");
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private JsonNode getDidDocument() throws Exception {
        String didDocument = mockMvc.perform(get("/.well-known/did.json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(didDocument);
    }
}
