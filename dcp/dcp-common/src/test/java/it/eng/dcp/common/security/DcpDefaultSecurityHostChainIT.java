package it.eng.dcp.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A host that defines its own {@link SecurityFilterChain}, as the connector does: the library registers no
 * chain, no user and no password encoder, and the host's chain alone decides.
 */
@SpringBootTest(classes = {DcpSecurityTestHost.class, DcpDefaultSecurityHostChainIT.HostSecurity.class}, properties = {
        "test.verifier.enabled=true",
        "dcp.admin.users[0].username=issuer-admin",
        "dcp.admin.users[0].password={noop}issuer-secret",
        "dcp.admin.users[0].authorities[0]=DCP_ISSUER_ADMIN"})
@AutoConfigureMockMvc
class DcpDefaultSecurityHostChainIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("The library registers none of its chains next to the host's chain")
    void hostChain_libraryRegistersNothing() {
        Map<String, SecurityFilterChain> chains = context.getBeansOfType(SecurityFilterChain.class);

        assertEquals(1, chains.size());
        assertTrue(chains.containsKey("hostSecurityFilterChain"));
        assertFalse(context.containsBean("dcpAdminUserDetailsService"));
        assertFalse(context.containsBean("dcpAdminPasswordEncoder"));
    }

    @Test
    @DisplayName("The host's chain decides: the library's administration and protocol rules do not apply")
    void hostChain_decides() throws Exception {
        mockMvc.perform(post("/api/issuer/key/rotate")).andExpect(status().isOk());
        mockMvc.perform(get("/issuer/metadata")).andExpect(status().isOk());
        mockMvc.perform(get("/some/other/path")).andExpect(status().isOk());
    }

    @Configuration
    static class HostSecurity {

        @Bean
        @Order(1)
        SecurityFilterChain hostSecurityFilterChain(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                    .csrf(AbstractHttpConfigurer::disable)
                    .build();
        }
    }
}
