package it.eng.connector.integration;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.security.DcpCaller;
import it.eng.dcp.common.security.DcpCallerVerifier;
import it.eng.tools.auth.jwt.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * With {@code application.auth.dcp.enabled=false} DSP paths keep the configured authentication mode
 * ({@code INTERNAL} here), while the DCP protocol zone remains authenticated.
 */
@TestPropertySource(properties = {
        "application.auth.dcp.enabled=false",
        "dcp.connector-did=did:web:localhost%3A8080:dcp-disabled",
        "dcp.keystore.path=src/main/resources/eckey.p12"
})
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
class DcpProtocolAuthenticationDisabledIT extends BaseIntegrationTest {

    private static final String CATALOG_REQUEST_PATH = "/" + TENANT_ID + "/catalog/request";

    @MockitoBean
    private DcpCallerVerifier dcpCallerVerifier;

    @Autowired
    private JwtService jwtService;

    @Test
    @DisplayName("The DCP protocol zone stays authenticated when DCP authentication is disabled for DSP")
    void dcpProtocolStillRequiresSelfIssuedToken() throws Exception {
        String selfIssuedToken = "valid-dcp-protocol-token";
        when(dcpCallerVerifier.verify(eq(selfIssuedToken), any(ParticipantContext.class)))
                .thenAnswer(invocation -> new DcpCaller("did:web:holder", invocation.getArgument(1), Map.of(), List.of()));

        mockMvc.perform(get("/issuer/metadata"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/issuer/metadata")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + selfIssuedToken))
                .andExpect(status().is(allOf(not(401), not(403))));

        verify(dcpCallerVerifier).verify(eq(selfIssuedToken), any(ParticipantContext.class));
    }

    @Test
    @DisplayName("The configured INTERNAL protocol token authenticates and DCP is not consulted")
    void internalProtocolToken_isAuthenticated() throws Exception {
        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.issueProtocolToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().is(allOf(not(401), not(403))));

        verify(dcpCallerVerifier, never()).verify(any(String.class), any(ParticipantContext.class));
    }

    @Test
    @DisplayName("A Self-Issued ID Token is not accepted and DCP is not consulted")
    void selfIssuedToken_getsUnauthorized() throws Exception {
        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer self.issued.token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        verify(dcpCallerVerifier, never()).verify(any(String.class), any(ParticipantContext.class));
    }
}
