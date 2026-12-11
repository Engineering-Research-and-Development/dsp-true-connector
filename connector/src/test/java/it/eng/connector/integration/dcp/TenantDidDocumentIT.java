package it.eng.connector.integration.dcp;

import it.eng.connector.integration.BaseIntegrationTest;
import it.eng.dcp.common.config.DidDocumentConfig;
import it.eng.dcp.common.service.KeyService;
import it.eng.dcp.common.util.DidUrlConverter;
import it.eng.tools.model.Tenant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies DID document serving for path-routed connector tenants.
 */
@TestPropertySource(properties = {
        "dcp.participant.resolver=path",
        "server.port=0"
})
class TenantDidDocumentIT extends BaseIntegrationTest {

    private static final String TENANT_A = "did-document-tenant-a";
    private static final String TENANT_B = "did-document-tenant-b";
    private static final String DISABLED_TENANT = "did-document-disabled";

    @Autowired
    private DidDocumentConfig didDocumentConfig;

    @MockitoBean
    private KeyService keyService;

    @BeforeEach
    void createTenantFixtures() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("EC");
        keyPairGenerator.initialize(256);
        KeyPair tenantAKey = keyPairGenerator.generateKeyPair();
        KeyPair tenantBKey = keyPairGenerator.generateKeyPair();
        when(keyService.loadOrCreateKeyPair(any(DidDocumentConfig.class), eq(TENANT_A))).thenReturn(tenantAKey);
        when(keyService.loadOrCreateKeyPair(any(DidDocumentConfig.class), eq(TENANT_B))).thenReturn(tenantBKey);
        when(keyService.getKidFromPublicKey(any(DidDocumentConfig.class), eq(tenantAKey))).thenReturn("tenant-a-kid");
        when(keyService.getKidFromPublicKey(any(DidDocumentConfig.class), eq(tenantBKey))).thenReturn("tenant-b-kid");
        when(keyService.convertPublicKeyToJWK(any(DidDocumentConfig.class), eq(tenantAKey)))
                .thenReturn(Map.of("kty", "EC", "kid", "tenant-a-kid", "x", "tenant-a-x", "y", "tenant-a-y"));
        when(keyService.convertPublicKeyToJWK(any(DidDocumentConfig.class), eq(tenantBKey)))
                .thenReturn(Map.of("kty", "EC", "kid", "tenant-b-kid", "x", "tenant-b-x", "y", "tenant-b-y"));
        tenantRepository.save(tenant(TENANT_A, true));
        tenantRepository.save(tenant(TENANT_B, true));
        tenantRepository.save(tenant(DISABLED_TENANT, false));
    }

    @AfterEach
    void removeTenantFixtures() {
        tenantRepository.deleteById(TENANT_A);
        tenantRepository.deleteById(TENANT_B);
        tenantRepository.deleteById(DISABLED_TENANT);
    }

    @Test
    @DisplayName("serves each tenant DID and advertises its tenant-prefixed service")
    void servesParticipantSpecificDidDocuments() throws Exception {
        assertTenantDocument(TENANT_A, "tenant-a-kid", "tenant-a-x");
        assertTenantDocument(TENANT_B, "tenant-b-kid", "tenant-b-x");
    }

    @Test
    @DisplayName("returns not found for root, unknown, and disabled participant DID routes")
    void rejectsUnscopedUnknownAndDisabledDidRoutes() throws Exception {
        mockMvc.perform(get("/.well-known/did.json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/unknown-did-document-tenant/did.json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/" + DISABLED_TENANT + "/did.json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
    }

    private void assertTenantDocument(String tenantId, String expectedKid, String expectedX) throws Exception {
        String baseUrl = didDocumentConfig.getEffectiveBaseUrl().replaceAll("/+$", "");
        String expectedDid = DidUrlConverter.convertUrlToDid(baseUrl) + ":" + tenantId;
        String expectedServiceEndpoint = baseUrl + "/" + tenantId + "/dcp";

        mockMvc.perform(get("/" + tenantId + "/did.json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(expectedDid))
                .andExpect(jsonPath("$.verificationMethod[0].publicKeyJwk.kid")
                        .value(expectedDid + "#" + expectedKid))
                .andExpect(jsonPath("$.verificationMethod[0].publicKeyJwk.x").value(expectedX))
                .andExpect(jsonPath("$.service[0].serviceEndpoint").value(expectedServiceEndpoint));
    }

    private static Tenant tenant(String tenantId, boolean enabled) {
        return Tenant.Builder.newInstance()
                .id(tenantId)
                .name(tenantId)
                .participantId("urn:connector:" + tenantId)
                .bucketName("dsp-" + tenantId)
                .enabled(enabled)
                .build();
    }
}
