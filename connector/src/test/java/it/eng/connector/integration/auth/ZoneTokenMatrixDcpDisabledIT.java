package it.eng.connector.integration.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = {
        "application.auth.dcp.enabled=false",
        "dcp.connector-did=did:web:localhost%3A8080:dcp-on",
        "dcp.keystore.path=src/main/resources/eckey.p12",
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false"
})
class ZoneTokenMatrixDcpDisabledIT extends ZoneTokenMatrixTestSupport {

    @Test
    @DisplayName("OpenAPI paths are denied when documentation endpoints are disabled")
    void disabledOpenApiPathIsDenied() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isForbidden());
    }
}
