package it.eng.connector.integration.dcp;

import com.nimbusds.jwt.JWTClaimsSet;
import it.eng.connector.integration.BaseIntegrationTest;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.security.DcpCallerVerifier;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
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

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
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
    private static final String HOLDER_TOKEN = "valid-holder-verifier-token";
    private static final String HOLDER_ACCESS_TOKEN = "holder-issued-access-token";
    private static final String PRESENTATION_QUERY = """
            {"@context":["https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"],
             "type":"PresentationQueryMessage",
             "scope":["org.eclipse.dspace.dcp.vc.type:MembershipCredential"]}
            """;

    @MockitoBean
    private DcpCallerVerifier dcpCallerVerifier;

    @MockitoBean
    private SelfIssuedIdTokenService selfIssuedIdTokenService;

    @Autowired
    private JwtService jwtService;

    @Test
    @DisplayName("The holder validates DCP requests when DSP DCP authentication is disabled")
    void holderProtocolPathUsesItsOwnTokenValidation() throws Exception {
        when(selfIssuedIdTokenService.validateToken(eq(HOLDER_TOKEN), any(ParticipantContext.class)))
                .thenReturn(new JWTClaimsSet.Builder()
                        .issuer("did:web:verifier")
                        .subject("did:web:verifier")
                        .claim("token", HOLDER_ACCESS_TOKEN)
                        .build());
        when(selfIssuedIdTokenService.validateAccessToken(eq(HOLDER_ACCESS_TOKEN), eq("did:web:verifier"),
                any(ParticipantContext.class)))
                .thenReturn(new JWTClaimsSet.Builder()
                        .issuer(DcpProtocolAuthenticationIT.CONNECTOR_DID)
                        .subject("did:web:holder")
                        .claim("scope", List.of("org.eclipse.dspace.dcp.vc.type:MembershipCredential"))
                        .build());

        mockMvc.perform(post("/dcp/presentations/query")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + HOLDER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PRESENTATION_QUERY))
                .andExpect(status().isOk());

        verify(selfIssuedIdTokenService).validateToken(eq(HOLDER_TOKEN), any(ParticipantContext.class));
        verify(dcpCallerVerifier, never()).verify(anyString(), any(ParticipantContext.class));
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
