package it.eng.dcp.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A minimal standalone host with no security of its own: the library registers its default chains, with
 * administration users configured and DCP authentication of the protocol endpoints enabled.
 */
@SpringBootTest(classes = DcpSecurityTestHost.class, properties = {
        "test.verifier.enabled=true",
        "dcp.security.protocol-authentication.enabled=true",
        "dcp.admin.users[0].username=issuer-admin",
        "dcp.admin.users[0].password={noop}issuer-secret",
        "dcp.admin.users[0].authorities[0]=DCP_ISSUER_ADMIN",
        "dcp.admin.users[1].username=holder-admin",
        "dcp.admin.users[1].password={noop}holder-secret",
        "dcp.admin.users[1].authorities[0]=DCP_HOLDER_ADMIN"})
@AutoConfigureMockMvc
class DcpDefaultSecurityStandaloneIT {

    private static final String BEARER = "Bearer ";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("The library registers its four default chains")
    void defaultChains_registered() {
        assertEquals(4, context.getBeansOfType(SecurityFilterChain.class).size());
    }

    @ParameterizedTest(name = "POST {0} without credentials")
    @ValueSource(strings = {"/api/issuer/key/rotate", "/api/issuer/requests/r1/approve", "/api/key/rotate",
            "/api/did/regenerate", "/api/v1/dcp/credentials", "/api/dev/token/generate", "/api/issuer/not-yet-mapped"})
    @DisplayName("Administration endpoints answer 401 with a Basic challenge without credentials")
    void adminEndpoint_noCredentials_returns401(String path) throws Exception {
        mockMvc.perform(post(path))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Basic")));
    }

    @Test
    @DisplayName("Administration endpoints answer 401 for a wrong password and for an unknown user")
    void adminEndpoint_badCredentials_returns401() throws Exception {
        mockMvc.perform(post("/api/issuer/key/rotate").with(httpBasic("issuer-admin", "wrong")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/issuer/key/rotate").with(httpBasic("nobody", "issuer-secret")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Administration endpoints ignore a Bearer token and answer 401")
    void adminEndpoint_bearerToken_returns401() throws Exception {
        mockMvc.perform(post("/api/issuer/key/rotate")
                        .header(HttpHeaders.AUTHORIZATION, BEARER + DcpSecurityTestHost.VALID_TOKEN))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "POST {0} as holder-admin")
    @ValueSource(strings = {"/api/issuer/key/rotate", "/api/issuer/requests/r1/approve"})
    @DisplayName("Issuer administration endpoints answer 403 for a user without DCP_ISSUER_ADMIN")
    void issuerAdminEndpoint_wrongAuthority_returns403(String path) throws Exception {
        mockMvc.perform(post(path).with(httpBasic("holder-admin", "holder-secret")))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "POST {0} as issuer-admin")
    @ValueSource(strings = {"/api/key/rotate", "/api/did/regenerate", "/api/v1/dcp/credentials", "/api/dev/token/generate"})
    @DisplayName("Holder administration endpoints answer 403 for a user without DCP_HOLDER_ADMIN")
    void holderAdminEndpoint_wrongAuthority_returns403(String path) throws Exception {
        mockMvc.perform(post(path).with(httpBasic("issuer-admin", "issuer-secret")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Administration endpoints answer 200 for a user with the matching authority")
    void adminEndpoint_matchingAuthority_returns200() throws Exception {
        mockMvc.perform(post("/api/issuer/key/rotate").with(httpBasic("issuer-admin", "issuer-secret")))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/key/rotate").with(httpBasic("holder-admin", "holder-secret")))
                .andExpect(status().isOk());
    }

    @ParameterizedTest(name = "GET {0} without a token")
    @ValueSource(strings = {"/issuer/metadata", "/issuer/requests/r1", "/dcp/presentations/query", "/tenant-a/dcp/credentials",
            "/tenant-a/issuer/metadata"})
    @DisplayName("Protocol endpoints answer 401 without a Self-Issued ID Token")
    void protocolEndpoint_noToken_returns401(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Protocol endpoints answer 401 for an invalid token, a malformed header and Basic credentials")
    void protocolEndpoint_invalidCredentials_returns401() throws Exception {
        mockMvc.perform(get("/dcp/presentations/query").header(HttpHeaders.AUTHORIZATION, BEARER + "forged"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/dcp/presentations/query").header(HttpHeaders.AUTHORIZATION, "Token abc"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/dcp/presentations/query").with(httpBasic("issuer-admin", "issuer-secret")))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "GET {0} with a valid token")
    @ValueSource(strings = {"/issuer/metadata", "/dcp/presentations/query", "/tenant-a/dcp/credentials"})
    @DisplayName("Protocol endpoints answer 200 for a valid Self-Issued ID Token")
    void protocolEndpoint_validToken_returns200(String path) throws Exception {
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, BEARER + DcpSecurityTestHost.VALID_TOKEN))
                .andExpect(status().isOk());
    }

    @ParameterizedTest(name = "GET {0} anonymously")
    @ValueSource(strings = {"/.well-known/did.json", "/connectora/did.json", "/issuer/did.json", "/api/issuer/did.json",
            "/issuer/status/list-1", "/tenant-a/issuer/status/list-1", "/actuator/health", "/actuator/health/liveness"})
    @DisplayName("DID documents, status lists and health need no credentials")
    void publicEndpoint_anonymous_returns200(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("A path below /api/issuer that looks like a participant status list stays an administration path")
    void apiIssuerStatusPath_anonymous_returns401() throws Exception {
        mockMvc.perform(get("/api/issuer/status/list-1")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "GET {0} anonymously")
    @ValueSource(strings = {"/some/other/path", "/actuator/env", "/actuator/env/did.json", "/issuer-status/list-1"})
    @DisplayName("Paths outside the endpoint groups are denied")
    void otherPath_anonymous_isDenied(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("A DID document is public for GET only")
    void didDocument_post_isDenied() throws Exception {
        mockMvc.perform(post("/connectora/did.json")).andExpect(status().isForbidden());
    }
}
