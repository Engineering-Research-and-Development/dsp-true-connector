package it.eng.connector.integration.dcp;

import it.eng.connector.dcp.TenantParticipantContextProvider;
import it.eng.connector.integration.BaseIntegrationTest;
import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.tools.controller.ApiEndpoints;
import it.eng.tools.model.TenantCreateRequest;
import it.eng.tools.s3.repository.BucketCredentialsRepository;
import it.eng.tools.serializer.ToolsSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies that tenant lifecycle changes are visible to the DCP participant provider immediately.
 */
class TenantParticipantContextIT extends BaseIntegrationTest {

    private static final String TENANT_ID = "participant-context-it";
    private static final String BUCKET_NAME = "dsp-" + TENANT_ID;

    @Autowired
    private DcpProperties dcpProperties;

    @Autowired
    private DidDocumentConfig didDocumentConfig;

    @Autowired
    private BucketCredentialsRepository bucketCredentialsRepository;

    @AfterEach
    void cleanUpTenant() {
        tenantRepository.deleteById(TENANT_ID);
        bucketCredentialsRepository.deleteById(BUCKET_NAME);
    }

    @Test
    @DisplayName("a new tenant becomes a participant and disabling it takes effect immediately")
    void tenantLifecycleIsReflectedByProvider() throws Exception {
        TenantCreateRequest request = TenantCreateRequest.Builder.newInstance()
                .id(TENANT_ID)
                .name("Participant Context IT")
                .description("DCP participant context integration test")
                .participantId("urn:connector:" + TENANT_ID)
                .enabled(true)
                .automaticNegotiation(false)
                .automaticTransfer(false)
                .build();

        mockMvc.perform(post(ApiEndpoints.TENANTS_V1)
                        .with(user("super").roles("SUPER_ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(Objects.requireNonNull(ToolsSerializer.serializePlain(request))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(TENANT_ID));

        ParticipantContextProvider provider =
                new TenantParticipantContextProvider(tenantRepository, dcpProperties, didDocumentConfig);
        ParticipantContext created = provider.findEnabled(TENANT_ID).orElseThrow();
        assertEquals(TENANT_ID, created.id());
        assertEquals(ParticipantState.ENABLED, created.state());

        mockMvc.perform(put(ApiEndpoints.TENANTS_V1 + "/" + TENANT_ID + "/disable")
                        .with(user("super").roles("SUPER_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        assertEquals(ParticipantState.DISABLED, provider.find(TENANT_ID).orElseThrow().state());
        assertTrue(provider.findEnabled(TENANT_ID).isEmpty());
    }
}
