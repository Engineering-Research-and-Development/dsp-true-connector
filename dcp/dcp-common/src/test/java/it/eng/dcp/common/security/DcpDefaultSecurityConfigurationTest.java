package it.eng.dcp.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DcpDefaultSecurityConfigurationTest {

    @ParameterizedTest
    @ValueSource(strings = {"/did.json", "/issuer/did.json", "/a/b/c/did.json", "/api/issuer/did.json",
            "/api/issuer/.well-known/did.json"})
    @DisplayName("GET and HEAD requests for a did.json at any depth match")
    void didDocumentRequestMatcher_getDidJson_matches(String path) {
        RequestMatcher matcher = DcpDefaultSecurityConfiguration.didDocumentRequestMatcher();

        assertTrue(matcher.matches(new MockHttpServletRequest("GET", path)));
        assertTrue(matcher.matches(new MockHttpServletRequest("HEAD", path)));
    }

    @Test
    @DisplayName("Other methods and paths do not match the DID document matcher")
    void didDocumentRequestMatcher_otherRequests_doNotMatch() {
        RequestMatcher matcher = DcpDefaultSecurityConfiguration.didDocumentRequestMatcher();

        assertFalse(matcher.matches(new MockHttpServletRequest("POST", "/issuer/did.json")));
        assertFalse(matcher.matches(new MockHttpServletRequest("GET", "/issuer/did.json.bak")));
        assertFalse(matcher.matches(new MockHttpServletRequest("GET", "/issuer/notdid.json")));
        assertFalse(matcher.matches(new MockHttpServletRequest("GET", "/actuator/env/did.json")));
    }

    @Test
    @DisplayName("The DID document matcher strips the context path")
    void didDocumentRequestMatcher_contextPath_stripped() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ctx/did.json");
        request.setContextPath("/ctx");

        assertTrue(DcpDefaultSecurityConfiguration.didDocumentRequestMatcher().matches(request));
    }

    @Test
    @DisplayName("Enabling protocol authentication without a verifier fails startup")
    void protocolAuthenticationEnabled_noVerifier_failsStartup() {
        new WebApplicationContextRunner()
                .withUserConfiguration(DcpSecurityTestHost.class)
                .withPropertyValues("dcp.security.protocol-authentication.enabled=true")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining("needs a DcpCallerVerifier bean"));
    }
}
