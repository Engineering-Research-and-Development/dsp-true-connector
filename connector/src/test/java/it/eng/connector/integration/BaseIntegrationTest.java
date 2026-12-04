package it.eng.connector.integration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import it.eng.connector.util.TestUtil;
import it.eng.negotiation.model.ContractNegotiation;
import it.eng.negotiation.serializer.NegotiationSerializer;
import it.eng.tools.controller.ApiEndpoints;
import it.eng.tools.model.IConstants;
import it.eng.tools.model.Tenant;
import it.eng.tools.repository.TenantRepository;
import it.eng.tools.s3.properties.S3Properties;
import it.eng.tools.s3.util.S3Utils;
import it.eng.tools.serializer.InstantDeserializer;
import it.eng.tools.serializer.InstantSerializer;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.wiremock.spring.EnableWireMock;

import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Slf4j
@SpringBootTest(
        webEnvironment = WebEnvironment.DEFINED_PORT,
        properties = {
                "server.port=8080"
        })
@AutoConfigureMockMvc
@EnableWireMock
@Testcontainers
public class BaseIntegrationTest {

    /** Default tenant ID used across all integration tests. */
    protected static final String TENANT_ID = "engineering-a";

    // starts a mongodb and s3 simulated cloud storage container; the containers are shared among all tests; docker must be running
    protected static final MongoDBContainer mongoDBContainer =
            new MongoDBContainer(DockerImageName.parse("mongo:7.0.12"))
                    .withReuse(false);

    private static final int S3_PORT = 9000;
    protected static final GenericContainer<?> s3StorageContainer = new GenericContainer<>(
            DockerImageName.parse("rustfs/rustfs:1.0.0-rc.6"))
            .withEnv("RUSTFS_ACCESS_KEY", S3Utils.ACCESS_KEY)
            .withEnv("RUSTFS_SECRET_KEY", S3Utils.SECRET_KEY)
            .withExposedPorts(S3_PORT)
            .withCommand("/data")
            .waitingFor(Wait.forHttp("/health").forPort(S3_PORT));

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected S3Properties s3Properties;
    @Autowired
    protected TenantRepository tenantRepository;
    protected JsonMapper jsonMapper;

    protected String createNewId() {
        return "urn:uuid:" + UUID.randomUUID().toString();
    }

    static {
        mongoDBContainer.start();
        // used for checking S3 storage during test debugging; will be exposed on random localhost port which can be checked with `docker ps`or some docker GUI
//        minIOContainer.addExposedPort(9001);
        s3StorageContainer.start();
    }

    protected static String getS3Url() {
        return "http://%s:%d".formatted(
                s3StorageContainer.getHost(),
                s3StorageContainer.getMappedPort(S3_PORT)
        );
    }

    /**
     * Returns the mapped host of the shared MongoDB test container.
     *
     * @return the MongoDB container host
     */
    public static String mongoHost() {
        return mongoDBContainer.getHost();
    }

    /**
     * Returns the mapped port of the shared MongoDB test container.
     *
     * @return the MongoDB container port
     */
    public static int mongoPort() {
        return mongoDBContainer.getFirstMappedPort();
    }

    @DynamicPropertySource
    static void containersProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.host", mongoDBContainer::getHost);
        registry.add("spring.data.mongodb.port", mongoDBContainer::getFirstMappedPort);
        registry.add("s3.endpoint", BaseIntegrationTest::getS3Url);
        registry.add("s3.externalPresignedEndpoint", BaseIntegrationTest::getS3Url);

        registry.add("s3.accessKey", () -> S3Utils.ACCESS_KEY);
        registry.add("s3.secretKey", () -> S3Utils.SECRET_KEY);
    }

    @BeforeEach
    public void setup() {
        SimpleModule instantConverterModule = new SimpleModule();
        instantConverterModule.addSerializer(Instant.class, new InstantSerializer());
        instantConverterModule.addDeserializer(Instant.class, new InstantDeserializer());
        jsonMapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .configure(MapperFeature.USE_ANNOTATIONS, false)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .addModule(instantConverterModule)
                .build();
        ensureDefaultTenant();
    }

    /**
     * Idempotently ensures the default Engineering tenant exists in the test database.
     * Called from {@code @BeforeEach} so each test method starts with a valid tenant,
     * even if a previous test's {@code @AfterEach} removed it.
     */
    protected void ensureDefaultTenant() {
        if (tenantRepository.findById(TENANT_ID).isEmpty()) {
            tenantRepository.save(Tenant.Builder.newInstance()
                    .id(TENANT_ID)
                    .name("EngineeringA")
                    .participantId("connector-engineering")
                    .bucketName(s3Properties.getBucketName() + "-" + TENANT_ID)
                    .enabled(true)
                    .build());
        }
    }

    protected JsonNode getContractNegotiationOverAPI() throws Exception {
        final ResultActions result =
                mockMvc.perform(
                        get(ApiEndpoints.NEGOTIATION_V1)
                                .param("role", IConstants.ROLE_CONSUMER)
                                .with(user(TestUtil.API_USER).password("password").roles("ADMIN"))
                                .contentType(MediaType.APPLICATION_JSON));

        result.andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON));

        JsonNode jsonNode = jsonMapper.readTree(result.andReturn().getResponse().getContentAsString());
        return jsonNode.path("response").path("data").path("content").get(0);
    }

    protected JsonNode getContractNegotiationOverAPI(String contractNegotiationId)
            throws Exception, JsonProcessingException, JsonMappingException, UnsupportedEncodingException {
        final ResultActions result =
                mockMvc.perform(
                        get(ApiEndpoints.NEGOTIATION_V1 + "/" + contractNegotiationId)
                                .with(user(TestUtil.API_USER).password("password").roles("ADMIN"))
                                .contentType(MediaType.APPLICATION_JSON));

        result.andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON));

        return jsonMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected ContractNegotiation getContractNegotiationOverAPI(String consumerPid, String providerPid) throws Exception {
        final ResultActions result =
                mockMvc.perform(
                        get(ApiEndpoints.NEGOTIATION_V1)
                                .with(user(TestUtil.API_USER).password("password").roles("ADMIN"))
                                .param("consumerPid", consumerPid)
                                .param("providerPid", providerPid)
                                .contentType(MediaType.APPLICATION_JSON));

        result.andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON));
        String json = result.andReturn().getResponse().getContentAsString();
        JsonNode jsonNode = jsonMapper.readTree(json);
        JsonNode toDeserialize = jsonNode.path("response").path("data").path("content").get(0);
        return NegotiationSerializer.deserializePlain(toDeserialize.toPrettyString(), ContractNegotiation.class);
    }

    protected void offerCheck(ContractNegotiation contractNegotiation, String offerId) {
        assertEquals(offerId, contractNegotiation.getOffer().getOriginalId());
    }

    protected void agreementCheck(ContractNegotiation contractNegotiation) {
        assertNotNull(contractNegotiation.getAgreement());
    }

    /**
     * Returns the default tenant's bucket provisioned during application startup.
     *
     * @return the persisted tenant bucket name
     */
    protected String getTenantBucketName() {
        return tenantRepository.findById(TENANT_ID).orElseThrow().getBucketName();
    }

    protected Map<String, String> createS3EndpointProperties(String objectKey) {
        return Map.of(
                S3Utils.OBJECT_KEY, objectKey,
                S3Utils.BUCKET_NAME, getTenantBucketName(),
                S3Utils.ENDPOINT_OVERRIDE, s3Properties.getEndpoint(),
                S3Utils.REGION, s3Properties.getRegion(),
                S3Utils.ACCESS_KEY, s3Properties.getAccessKey(),
                S3Utils.SECRET_KEY, s3Properties.getSecretKey()
        );
    }
}
