package it.eng.connector.integration.dcp;

import it.eng.catalog.model.Catalog;
import it.eng.catalog.model.Dataset;
import it.eng.catalog.repository.CatalogRepository;
import it.eng.catalog.repository.DataServiceRepository;
import it.eng.catalog.repository.DatasetRepository;
import it.eng.catalog.repository.DistributionRepository;
import it.eng.catalog.util.CatalogMockObjectUtil;
import it.eng.connector.integration.BaseIntegrationTest;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.negotiation.model.Action;
import it.eng.negotiation.model.ContractNegotiation;
import it.eng.negotiation.model.ContractRequestMessage;
import it.eng.negotiation.model.NegotiationMockObjectUtil;
import it.eng.negotiation.model.Offer;
import it.eng.negotiation.model.Permission;
import it.eng.negotiation.repository.ContractNegotiationRepository;
import it.eng.negotiation.repository.OfferRepository;
import it.eng.negotiation.serializer.NegotiationSerializer;
import it.eng.tools.controller.ApiEndpoints;
import it.eng.tools.model.TenantCreateRequest;
import it.eng.tools.repository.ArtifactRepository;
import it.eng.tools.s3.repository.BucketCredentialsRepository;
import it.eng.tools.s3.service.S3ClientService;
import it.eng.tools.s3.util.S3Utils;
import it.eng.tools.serializer.ToolsSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;

import static it.eng.connector.dcp.TenantParticipantContextProvider.tenantDid;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies that in DCP path mode a tenant's participant ID is its DID.
 */
@TestPropertySource(properties = {"dcp.participant.resolver=path", "server.port=18479"})
class TenantParticipantIdPathModeIT extends BaseIntegrationTest {

    private static final String PATH_TENANT = "participant-id-path-it";
    private static final String BUCKET_NAME = "dsp-" + PATH_TENANT;

    @Autowired
    private DidDocumentConfig didDocumentConfig;
    @Autowired
    private BucketCredentialsRepository bucketCredentialsRepository;
    @Autowired
    private CatalogRepository catalogRepository;
    @Autowired
    private DatasetRepository datasetRepository;
    @Autowired
    private DataServiceRepository dataServiceRepository;
    @Autowired
    private DistributionRepository distributionRepository;
    @Autowired
    private ArtifactRepository artifactRepository;
    @Autowired
    private S3ClientService s3ClientService;
    @Autowired
    private ContractNegotiationRepository contractNegotiationRepository;
    @Autowired
    private OfferRepository offerRepository;

    @AfterEach
    void cleanUp() {
        contractNegotiationRepository.deleteAll();
        offerRepository.deleteAll();
        datasetRepository.deleteAll();
        catalogRepository.deleteAll();
        dataServiceRepository.deleteAll();
        distributionRepository.deleteAll();
        artifactRepository.deleteAll();
        tenantRepository.deleteById(PATH_TENANT);
        bucketCredentialsRepository.deleteById(BUCKET_NAME);
    }

    private String expectedDid() {
        return tenantDid(didDocumentConfig, PATH_TENANT);
    }

    private ResultActions createTenant(String participantId) throws Exception {
        TenantCreateRequest request = TenantCreateRequest.Builder.newInstance()
                .id(PATH_TENANT)
                .name("Participant Id Path IT")
                .participantId(participantId)
                .enabled(true)
                .build();
        return mockMvc.perform(post(ApiEndpoints.TENANTS_V1)
                .with(user("super").roles("SUPER_ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(Objects.requireNonNull(ToolsSerializer.serializePlain(request))));
    }

    @Test
    @DisplayName("an omitted participantId is stored as the tenant DID")
    void omittedParticipantIdDefaultsToDid() throws Exception {
        createTenant(null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.participantId").value(expectedDid()));
        assertEquals(expectedDid(), tenantRepository.findById(PATH_TENANT).orElseThrow().getParticipantId());
    }

    @Test
    @DisplayName("a participantId equal to the tenant DID is accepted")
    void equalParticipantIdIsAccepted() throws Exception {
        createTenant(expectedDid())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.participantId").value(expectedDid()));
    }

    @Test
    @DisplayName("a participantId different from the tenant DID is rejected with 400")
    void differentParticipantIdIsRejected() throws Exception {
        createTenant("urn:connector:" + PATH_TENANT)
                .andExpect(status().isBadRequest());
        assertFalse(tenantRepository.findById(PATH_TENANT).isPresent());
    }

    @Test
    @WithMockUser(roles = "CONNECTOR")
    @DisplayName("a negotiation offer without assigner for a path-mode tenant carries the tenant DID")
    void offerAssignerIsTenantDid() throws Exception {
        createTenant(null).andExpect(status().isOk());

        Catalog catalog = CatalogMockObjectUtil.createNewCatalog();
        catalog.injectTenantId(PATH_TENANT);
        Dataset dataset = catalog.getDataset().stream().findFirst().orElseThrow();
        dataset.injectTenantId(PATH_TENANT);
        catalogRepository.save(catalog);
        datasetRepository.saveAll(catalog.getDataset());
        dataServiceRepository.saveAll(catalog.getService());
        distributionRepository.saveAll(catalog.getDistribution());
        artifactRepository.save(dataset.getArtifact());
        s3ClientService.uploadFile(new ByteArrayInputStream("Hello".getBytes()),
                Map.of(S3Utils.OBJECT_KEY, dataset.getId(),
                        S3Utils.BUCKET_NAME, BUCKET_NAME,
                        S3Utils.ENDPOINT_OVERRIDE, s3Properties.getEndpoint(),
                        S3Utils.REGION, s3Properties.getRegion(),
                        S3Utils.ACCESS_KEY, s3Properties.getAccessKey(),
                        S3Utils.SECRET_KEY, s3Properties.getSecretKey()),
                MediaType.TEXT_PLAIN_VALUE, "attachment; filename=hello.txt").get();

        Permission permission = Permission.Builder.newInstance()
                .action(Action.USE)
                .constraint(Collections.singletonList(NegotiationMockObjectUtil.CONSTRAINT_COUNT_5))
                .build();
        String datasetOfferId = dataset.getHasPolicy().stream().findFirst().orElseThrow().getId();
        Offer offerRequest = Offer.Builder.newInstance()
                .id(datasetOfferId)
                .target(dataset.getId())
                .permission(Collections.singletonList(permission))
                .build();
        ContractRequestMessage message = ContractRequestMessage.Builder.newInstance()
                .callbackAddress(NegotiationMockObjectUtil.CALLBACK_ADDRESS)
                .consumerPid(NegotiationMockObjectUtil.CONSUMER_PID)
                .offer(offerRequest)
                .build();

        mockMvc.perform(post("/" + PATH_TENANT + "/negotiations/request")
                        .content(Objects.requireNonNull(NegotiationSerializer.serializeProtocol(message)))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isCreated());

        ContractNegotiation stored = contractNegotiationRepository.findAll().stream().findFirst().orElseThrow();
        assertEquals(expectedDid(), stored.getAssigner());
        assertEquals(expectedDid(), stored.getOffer().getAssigner());
    }
}
