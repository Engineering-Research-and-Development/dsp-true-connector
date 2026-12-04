package it.eng.connector.integration;

import it.eng.dcp.common.participant.ParticipantContext;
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

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * With {@code application.auth.dcp.enabled=false} the tenant protocol paths keep the configured authentication
 * mode ({@code INTERNAL} here) and DCP verification is never attempted.
 */
@TestPropertySource(properties = "application.auth.dcp.enabled=false")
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
