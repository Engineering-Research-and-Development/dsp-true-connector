package it.eng.dcp.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A minimal standalone host with no administration user and the shipped defaults, as the standalone Issuer is
 * by default: every administration request is denied, protocol endpoints are left to their own token check
 * (a verifier bean alone does not switch on DCP authentication in the chain) and the public endpoints stay
 * reachable.
 */
@SpringBootTest(classes = DcpSecurityTestHost.class, properties = "test.verifier.enabled=true")
@AutoConfigureMockMvc
class DcpDefaultSecurityFailClosedIT {

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest(name = "POST {0} without credentials")
    @ValueSource(strings = {"/api/issuer/key/rotate", "/api/issuer/requests/r1/approve", "/api/key/rotate",
            "/api/dev/token/generate"})
    @DisplayName("Without administration users every administration request without credentials gets 401")
    void adminEndpoint_noUsersNoCredentials_returns401(String path) throws Exception {
        mockMvc.perform(post(path)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "POST {0} with Basic credentials")
    @ValueSource(strings = {"/api/issuer/key/rotate", "/api/key/rotate"})
    @DisplayName("Without administration users any Basic credentials get 401")
    void adminEndpoint_noUsersWithCredentials_returns401(String path) throws Exception {
        mockMvc.perform(post(path).with(httpBasic("admin", "admin"))).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("By default the chain lets protocol requests through to the endpoint's own token check")
    void protocolEndpoint_defaults_reachesEndpoint() throws Exception {
        mockMvc.perform(get("/issuer/metadata")).andExpect(status().isOk());
        mockMvc.perform(get("/dcp/presentations/query")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Without administration users the public endpoints keep working and other paths are denied")
    void publicEndpoints_noUsers_unchanged() throws Exception {
        mockMvc.perform(get("/.well-known/did.json")).andExpect(status().isOk());
        mockMvc.perform(get("/issuer/status/list-1")).andExpect(status().isOk());
        mockMvc.perform(get("/some/other/path")).andExpect(status().isForbidden());
    }
}
