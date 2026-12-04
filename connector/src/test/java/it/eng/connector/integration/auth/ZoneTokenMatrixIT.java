package it.eng.connector.integration.auth;

import it.eng.datatransfer.service.TransferProcessStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.TestPropertySource;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = {
        "application.auth.dcp.enabled=true",
        "dcp.connector-did=did:web:localhost%3A8080:dcp-on",
        "dcp.keystore.path=src/main/resources/eckey.p12",
        "springdoc.api-docs.enabled=true",
        "springdoc.swagger-ui.enabled=true"
})
class ZoneTokenMatrixIT extends ZoneTokenMatrixTestSupport {

    @MockitoBean
    private TransferProcessStrategy transferProcessStrategy;

    @BeforeEach
    void allowArtifactRequestToReachTransferCheck() {
        when(transferProcessStrategy.isDataTransferStarted("consumer", "provider")).thenReturn(false);
    }

    @ParameterizedTest(name = "GET {0} without credentials reaches the public zone")
    @ValueSource(strings = {
            "/actuator/health",
            "/actuator/health/liveness",
            "/.well-known/did.json",
            "/dcp-on/did.json",
            "/issuer/status/not-found",
            "/engineering-a/issuer/status/not-found",
            "/error",
            "/.well-known/dspace-version",
            "/public/tenant",
            "/v3/api-docs",
            "/swagger-ui/index.html"
    })
    @DisplayName("The public allow-list does not require credentials")
    void publicPathWithoutCredentialsReachesHandler(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().is(allOf(not(401), not(403))));
    }

    @Test
    @DisplayName("The public artifact path reaches its transfer precondition without credentials")
    void artifactPathWithoutCredentialsReachesTransferCheck() throws Exception {
        mockMvc.perform(get("/artifacts/Y29uc3VtZXJ8cHJvdmlkZXI"))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    @DisplayName("A path outside every zone is denied")
    void unmatchedPathIsDenied() throws Exception {
        mockMvc.perform(get("/unmatched-security-zone-path"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("DCP holder administration endpoints accept connector admin roles")
    void dcpAdministrationEndpointUsesConnectorAdminRole() throws Exception {
        mockMvc.perform(get("/api/v1/dcp/zone-matrix-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(superAdminAccessToken())))
                .andExpect(status().isNotFound());
    }
}
