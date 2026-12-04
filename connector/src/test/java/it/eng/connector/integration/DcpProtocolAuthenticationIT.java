package it.eng.connector.integration;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.security.DcpCaller;
import it.eng.dcp.common.security.DcpCallerVerifier;
import it.eng.tools.auth.jwt.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * With {@code application.auth.dcp.enabled=true} DCP replaces the configured authentication mode on the tenant
 * protocol paths: a Self-Issued ID Token verified for the routed participant authenticates, everything else gets 401.
 */
@TestPropertySource(properties = {
        "application.auth.dcp.enabled=true",
        "dcp.connector-did=" + DcpProtocolAuthenticationIT.CONNECTOR_DID
})
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
class DcpProtocolAuthenticationIT extends BaseIntegrationTest {

    static final String CONNECTOR_DID = "did:web:localhost%3A8080:dcp-on";

    private static final String CATALOG_REQUEST_PATH = "/" + TENANT_ID + "/catalog/request";
    private static final String SI_TOKEN = "valid-self-issued-id-token";
    private static final String BAD_TOKEN = "invalid-self-issued-id-token";
    private static final String BODY = "{}";

    @MockitoBean
    private DcpCallerVerifier dcpCallerVerifier;

    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void stubVerifier() throws Exception {
        when(dcpCallerVerifier.verify(eq(SI_TOKEN), any(ParticipantContext.class)))
                .thenAnswer(invocation -> new DcpCaller("did:web:holder", invocation.getArgument(1), Map.of(), List.of()));
        when(dcpCallerVerifier.verify(eq(BAD_TOKEN), any(ParticipantContext.class)))
                .thenThrow(new SecurityException("invalid token"));
    }

    @Test
    @DisplayName("A verified Self-Issued ID Token authenticates on a tenant protocol path")
    void validSelfIssuedToken_isAuthenticated() throws Exception {
        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + SI_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().is(allOf(not(401), not(403))));

        ArgumentCaptor<ParticipantContext> participant = ArgumentCaptor.forClass(ParticipantContext.class);
        verify(dcpCallerVerifier).verify(eq(SI_TOKEN), participant.capture());
        assertEquals(CONNECTOR_DID, participant.getValue().did(), "aud is checked against the routed participant's DID");
    }

    @Test
    @DisplayName("An invalid Self-Issued ID Token, or one whose aud is not the routed participant's DID, gets 401")
    void invalidSelfIssuedToken_getsUnauthorized() throws Exception {
        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + BAD_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("The DCP protocol zone requires DCP authentication independently of the DSP zone")
    void dcpProtocolPathRequiresSelfIssuedToken() throws Exception {
        mockMvc.perform(get("/issuer/metadata"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/issuer/metadata")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + SI_TOKEN))
                .andExpect(status().is(allOf(not(401), not(403))));

        verify(dcpCallerVerifier).verify(eq(SI_TOKEN), any(ParticipantContext.class));
    }

    @Test
    @DisplayName("A request without a bearer token gets 401")
    void missingBearer_getsUnauthorized() throws Exception {
        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("The INTERNAL-mode protocol token is not accepted when DCP replaces the configured mode")
    void internalProtocolToken_getsUnauthorized() throws Exception {
        String internalToken = jwtService.issueProtocolToken();

        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + internalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized());

        verify(dcpCallerVerifier).verify(eq(internalToken), any(ParticipantContext.class));
    }

    @Test
    @DisplayName("A pre-authenticated CONNECTOR principal without a Self-Issued ID Token gets 401")
    void preAuthenticatedConnector_getsUnauthorized() throws Exception {
        mockMvc.perform(post(CATALOG_REQUEST_PATH)
                        .with(user("connector").roles("CONNECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized());

        verify(dcpCallerVerifier, never()).verify(any(), any());
    }
}
