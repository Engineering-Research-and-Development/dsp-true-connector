package it.eng.tools.util;

import com.sun.net.httpserver.HttpServer;
import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
import it.eng.tools.auth.ConnectorCredentialProvider;
import it.eng.tools.auth.M2mTokenCache;
import it.eng.tools.auth.M2mTokenUnavailableException;
import it.eng.tools.auth.keycloak.KeycloakAuthenticationService;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for CredentialUtils.
 *
 * <p>These tests focus on URL normalization logic to validate the string-based implementation
 * that handles all URL formats correctly including localhost, domain names, IPv4, and IPv6 addresses.
 *
 * <p>The tests cover:
 * <ul>
 *   <li>Localhost URLs with and without ports</li>
 *   <li>Domain names with and without ports</li>
 *   <li>IPv4 addresses with various port configurations</li>
 *   <li>IPv6 addresses (with required brackets)</li>
 *   <li>Standard port omission (80 for HTTP, 443 for HTTPS)</li>
 *   <li>Query parameters and fragments handling</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class CredentialUtilsTest {

    @Mock
    private M2mTokenCache m2mTokenCache;
    @Mock
    private ObjectProvider<ConnectorCredentialProvider> connectorCredentialProviderObjectProvider;
    @Mock
    private ConnectorCredentialProvider connectorCredentialProvider;
    @Mock
    private ObjectProvider<KeycloakAuthenticationService> keycloakServiceObjectProvider;
    @Mock
    private KeycloakAuthenticationService keycloakAuthenticationService;

    @Mock
    private SelfIssuedIdTokenService selfIssuedIdTokenService;
    @Mock
    private ParticipantContextProvider participantContextProvider;

    private CredentialUtils credentialUtils;
    private Method normalizeUrlMethod;
    private DcpProperties dcpProperties;

    @BeforeEach
    void setUp() throws Exception {
        dcpProperties = new DcpProperties();
        credentialUtils = new CredentialUtils(new OkHttpClient(), selfIssuedIdTokenService,
                participantContextProvider, dcpProperties,
                m2mTokenCache, connectorCredentialProviderObjectProvider, keycloakServiceObjectProvider);

        // Get access to the private normalizeUrl method using reflection
        normalizeUrlMethod = CredentialUtils.class.getDeclaredMethod("normalizeUrl", String.class);
        normalizeUrlMethod.setAccessible(true);
    }

    @Test
    @DisplayName("path mode resolves the remote DID document below the participant route")
    void pathModeResolvesParticipantDidDocumentFromTargetUrl() throws Exception {
        dcpProperties.getParticipant().setResolver(DcpProperties.ParticipantResolver.PATH);
        ReflectionTestUtils.setField(credentialUtils, "vpEnabled", true);
        ParticipantContext localParticipant = new ParticipantContext("default", "did:web:connector.example",
                new SigningKeyReference("keys.p12", "connector"), List.of(), Map.of(), null,
                ParticipantState.ENABLED);
        when(participantContextProvider.findEnabled("default")).thenReturn(Optional.of(localParticipant));
        when(selfIssuedIdTokenService.createStsCompatibleToken(anyString(), eq(localParticipant),
                ArgumentMatchers.any(String[].class))).thenReturn("signed-token");

        AtomicReference<String> resolvedPath = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/engineering-b/did.json", exchange -> {
            resolvedPath.set(exchange.getRequestURI().getPath());
            byte[] body = """
                    {"id":"did:web:127.0.0.1%%3A%d:engineering-b"}
                    """.formatted(server.getAddress().getPort()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            String targetUrl = "http://127.0.0.1:%d/engineering-b/transfers/request"
                    .formatted(server.getAddress().getPort());

            String authorization = credentialUtils.getConnectorCredentials(targetUrl);

            assertEquals("Bearer signed-token", authorization);
            assertEquals("/engineering-b/did.json", resolvedPath.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("fixed mode resolves the remote root DID document regardless of target path")
    void fixedModeResolvesRootDidDocumentForTargetWithPath() throws Exception {
        dcpProperties.getParticipant().setResolver(DcpProperties.ParticipantResolver.FIXED);
        ReflectionTestUtils.setField(credentialUtils, "vpEnabled", true);
        ParticipantContext localParticipant = new ParticipantContext("default", "did:web:connector.example",
                new SigningKeyReference("keys.p12", "connector"), List.of(), Map.of(), null,
                ParticipantState.ENABLED);
        when(participantContextProvider.findEnabled("default")).thenReturn(Optional.of(localParticipant));
        when(selfIssuedIdTokenService.createStsCompatibleToken(anyString(), eq(localParticipant),
                ArgumentMatchers.any(String[].class))).thenReturn("signed-token");
        AtomicReference<String> requestedPath = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            byte[] body = """
                    {"id":"did:web:127.0.0.1%%3A%d"}
                    """.formatted(server.getAddress().getPort()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            String targetUrl = "http://127.0.0.1:%d/engineering-b/transfers/request"
                    .formatted(server.getAddress().getPort());

            String authorization = credentialUtils.getConnectorCredentials(targetUrl);

            assertEquals("Bearer signed-token", authorization);
            assertEquals("/.well-known/did.json", requestedPath.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("path mode does not use a host DID when a participant DID cannot be resolved")
    void pathModeDoesNotFallBackToHostDidForParticipantTarget() throws Exception {
        dcpProperties.getParticipant().setResolver(DcpProperties.ParticipantResolver.PATH);
        ReflectionTestUtils.setField(credentialUtils, "vpEnabled", true);
        when(connectorCredentialProviderObjectProvider.getIfAvailable()).thenReturn(connectorCredentialProvider);
        when(m2mTokenCache.getOrFetch(ArgumentMatchers.eq("connector-m2m"), ArgumentMatchers.any()))
                .thenReturn("provider-token");
        AtomicReference<String> requestedPath = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            if ("/engineering-b/did.json".equals(requestedPath.get())) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                byte[] body = """
                        {"id":"did:web:127.0.0.1%%3A%d"}
                        """.formatted(server.getAddress().getPort()).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();

        try {
            String targetUrl = "http://127.0.0.1:%d/engineering-b/transfers/request"
                    .formatted(server.getAddress().getPort());

            String authorization = credentialUtils.getConnectorCredentials(targetUrl);

            assertEquals("Bearer provider-token", authorization);
            assertEquals("/engineering-b/did.json", requestedPath.get());
            verifyNoInteractions(selfIssuedIdTokenService);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("path mode resolves a remote host-only DID from its root document")
    void pathModeResolvesRemoteHostOnlyDid() throws Exception {
        dcpProperties.getParticipant().setResolver(DcpProperties.ParticipantResolver.PATH);
        ReflectionTestUtils.setField(credentialUtils, "vpEnabled", true);
        ParticipantContext localParticipant = new ParticipantContext("default", "did:web:connector.example",
                new SigningKeyReference("keys.p12", "connector"), List.of(), Map.of(), null,
                ParticipantState.ENABLED);
        when(participantContextProvider.findEnabled("default")).thenReturn(Optional.of(localParticipant));
        when(selfIssuedIdTokenService.createStsCompatibleToken(anyString(), eq(localParticipant),
                ArgumentMatchers.any(String[].class))).thenReturn("signed-token");
        AtomicReference<String> requestedPath = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            byte[] body = """
                    {"id":"did:web:127.0.0.1%%3A%d"}
                    """.formatted(server.getAddress().getPort()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            String targetUrl = "http://127.0.0.1:%d/transfers/request".formatted(server.getAddress().getPort());

            String authorization = credentialUtils.getConnectorCredentials(targetUrl);

            assertEquals("Bearer signed-token", authorization);
            assertEquals("/.well-known/did.json", requestedPath.get());
            verify(selfIssuedIdTokenService).createStsCompatibleToken(
                    "did:web:127.0.0.1%3A" + server.getAddress().getPort(), localParticipant, new String[0]);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Compare URI vs URL behavior with localhost")
    public void compareUriVsUrlWithLocalhost() throws Exception {
        String urlString = "http://localhost:8090";

        // Test with URI
        URI uri = URI.create(urlString);

        // Test with URL
        URL url = new URL(urlString);

        // Assertions to verify both work correctly
        assertNotNull(uri.getHost(), "URI.getHost() should not be null for localhost");
        assertNotNull(url.getHost(), "URL.getHost() should not be null for localhost");

        assertEquals("localhost", uri.getHost(), "URI should parse localhost correctly");
        assertEquals("localhost", url.getHost(), "URL should parse localhost correctly");

        assertEquals(8090, uri.getPort(), "URI should parse port correctly");
        assertEquals(8090, url.getPort(), "URL should parse port correctly");

        assertEquals("http", uri.getScheme(), "URI should parse scheme correctly");
        assertEquals("http", url.getProtocol(), "URL should parse protocol correctly");

        System.out.println("\n✅ Both URI and URL work correctly with localhost!");
    }
    /**
     * Invokes the private normalizeUrl method from CredentialUtils.
     *
     * @param url The URL to normalize
     * @return The normalized URL
     */
    private String invokeNormalizeUrl(String url) {
        try {
            return (String) normalizeUrlMethod.invoke(credentialUtils, url);
        } catch (Exception e) {
            throw new RuntimeException("Failed to invoke normalizeUrl method", e);
        }
    }

    @Test
    @DisplayName("Verify URI.create works correctly with localhost")
    void verifyUriCreateWorksWithLocalhost() {
        // Test to verify that URI.create() actually DOES work correctly with localhost
        String url = "http://localhost:8090/catalog/request";
        URI uri = URI.create(url);

        // Verify that getHost() returns "localhost" correctly
        String host = uri.getHost();

        assertNotNull(host, "URI.create() works correctly - getHost() should not be null");
        assertEquals("localhost", host, "Host should be parsed as 'localhost'");
        assertEquals(8090, uri.getPort(), "Port should be parsed as 8090");
        assertEquals("http", uri.getScheme(), "Scheme should be 'http'");
    }

    @Test
    @DisplayName("Test URL normalization - localhost with port")
    void testNormalizeUrl_LocalhostWithPort() {
        String url = "http://localhost:8090/catalog/request";
        String expected = "http://localhost:8090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from localhost with port");
    }

    @Test
    @DisplayName("Test URL normalization - localhost with port")
    void testNormalizeUrl_Localhost() {
        String url = "http://localhost:8090";
        String expected = "http://localhost:8090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from localhost with port");
    }

    @Test
    @DisplayName("Test URL normalization - localhost without port")
    void testNormalizeUrl_LocalhostWithoutPort() {
        String url = "http://localhost/catalog/request";
        String expected = "http://localhost";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from localhost without port");
    }

    @Test
    @DisplayName("Test URL normalization - domain with custom port")
    void testNormalizeUrl_DomainWithPort() {
        String url = "https://example.com:9090/dsp/catalog";
        String expected = "https://example.com:9090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from domain with custom port");
    }

    @Test
    @DisplayName("Test URL normalization - domain without port")
    void testNormalizeUrl_DomainWithoutPort() {
        String url = "https://example.com/catalog";
        String expected = "https://example.com";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from domain without port");
    }

    @Test
    @DisplayName("Test URL normalization - HTTP with standard port 80 should omit port")
    void testNormalizeUrl_HttpWithStandardPort() {
        String url = "http://example.com:80/catalog";
        String expected = "http://example.com";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should omit standard port 80 for HTTP");
    }

    @Test
    @DisplayName("Test URL normalization - HTTPS with standard port 443 should omit port")
    void testNormalizeUrl_HttpsWithStandardPort() {
        String url = "https://example.com:443/catalog";
        String expected = "https://example.com";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should omit standard port 443 for HTTPS");
    }

    @Test
    @DisplayName("Test URL normalization - URL with multiple path segments")
    void testNormalizeUrl_MultiplePathSegments() {
        String url = "http://localhost:8090/v1/catalog/datasets/123";
        String expected = "http://localhost:8090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should extract base URL regardless of path depth");
    }

    @Test
    @DisplayName("Test URL normalization - URL without path")
    void testNormalizeUrl_NoPath() {
        String url = "http://localhost:8090";
        String expected = "http://localhost:8090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should handle URL without path correctly");
    }

    @Test
    @DisplayName("Test URL normalization - URL with query parameters")
    void testNormalizeUrl_WithQueryParameters() {
        String url = "http://localhost:8090/catalog?filter=active";
        String expected = "http://localhost:8090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should extract base URL and ignore query parameters");
    }

    @Test
    @DisplayName("Test URL normalization - IPv4 address with port")
    void testNormalizeUrl_IPv4WithPort() {
        String url = "http://192.168.1.100:8080/catalog/request";
        String expected = "http://192.168.1.100:8080";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from IPv4 address with port");
    }

    @Test
    @DisplayName("Test URL normalization - IPv4 address without port")
    void testNormalizeUrl_IPv4WithoutPort() {
        String url = "http://192.168.1.100/catalog/request";
        String expected = "http://192.168.1.100";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from IPv4 address without port");
    }

    @Test
    @DisplayName("Test URL normalization - IPv4 address with standard port 80")
    void testNormalizeUrl_IPv4WithStandardPort80() {
        String url = "http://10.0.0.1:80/api/data";
        String expected = "http://10.0.0.1";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should omit standard port 80 for HTTP with IPv4");
    }

    @Test
    @DisplayName("Test URL normalization - IPv4 address with standard port 443")
    void testNormalizeUrl_IPv4WithStandardPort443() {
        String url = "https://172.16.0.1:443/secure/api";
        String expected = "https://172.16.0.1";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should omit standard port 443 for HTTPS with IPv4");
    }

    @Test
    @DisplayName("Test URL normalization - IPv6 address with port")
    void testNormalizeUrl_IPv6WithPort() {
        String url = "http://[2001:db8::1]:8080/catalog/request";
        String expected = "http://[2001:db8::1]:8080";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from IPv6 address with port");
    }

    @Test
    @DisplayName("Test URL normalization - IPv6 address without port")
    void testNormalizeUrl_IPv6WithoutPort() {
        String url = "http://[2001:db8::1]/catalog/request";
        String expected = "http://[2001:db8::1]";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from IPv6 address without port");
    }

    @Test
    @DisplayName("Test URL normalization - IPv6 localhost with port")
    void testNormalizeUrl_IPv6LocalhostWithPort() {
        String url = "http://[::1]:9090/api/data";
        String expected = "http://[::1]:9090";
        String actual = invokeNormalizeUrl(url);
        assertEquals(expected, actual, "Should correctly extract base URL from IPv6 localhost with port");
    }

    @Test
    @DisplayName("Verify URI.create works correctly with IPv4 address")
    void verifyUriCreateWorksWithIPv4() {
        String url = "http://192.168.1.100:8080/catalog/request";
        URI uri = URI.create(url);

        assertNotNull(uri.getHost(), "URI.create() should parse IPv4 host correctly");
        assertEquals("192.168.1.100", uri.getHost(), "Host should be parsed as IPv4 address");
        assertEquals(8080, uri.getPort(), "Port should be parsed as 8080");
        assertEquals("http", uri.getScheme(), "Scheme should be 'http'");
    }

    @Test
    @DisplayName("Verify URI.create works correctly with IPv6 address")
    void verifyUriCreateWorksWithIPv6() {
        String url = "http://[2001:db8::1]:8080/catalog/request";
        URI uri = URI.create(url);

        assertNotNull(uri.getHost(), "URI.create() should parse IPv6 host correctly");
        // Note: URI.getHost() returns IPv6 addresses WITH brackets
        assertEquals("[2001:db8::1]", uri.getHost(), "Host should be parsed as IPv6 address (with brackets)");
        assertEquals(8080, uri.getPort(), "Port should be parsed as 8080");
        assertEquals("http", uri.getScheme(), "Scheme should be 'http'");
    }

    @Test
    @DisplayName("getConnectorCredentials: should use the INTERNAL-mode provider/cache path when present")
    void getConnectorCredentials_providerPresent_usesCache() {
        when(connectorCredentialProviderObjectProvider.getIfAvailable()).thenReturn(connectorCredentialProvider);
        when(m2mTokenCache.getOrFetch(ArgumentMatchers.eq("connector-m2m"), ArgumentMatchers.any()))
                .thenReturn("m2m-token");

        String result = credentialUtils.getConnectorCredentials();

        assertEquals("Bearer m2m-token", result);
        verifyNoInteractions(keycloakServiceObjectProvider);
    }

    @Test
    @DisplayName("getConnectorCredentials: should use the Keycloak platform token when the INTERNAL provider is absent")
    void getConnectorCredentials_providerAbsent_usesKeycloak() {
        when(connectorCredentialProviderObjectProvider.getIfAvailable()).thenReturn(null);
        when(keycloakServiceObjectProvider.getIfAvailable()).thenReturn(keycloakAuthenticationService);
        when(keycloakAuthenticationService.getConnectorToken()).thenReturn("keycloak-token");

        String result = credentialUtils.getConnectorCredentials();

        assertEquals("Bearer keycloak-token", result);
    }

    @Test
    @DisplayName("getConnectorCredentials: should fall back to Keycloak when the provider is present but yields no token")
    void getConnectorCredentials_providerPresentButNoToken_fallsBackToKeycloak() {
        when(connectorCredentialProviderObjectProvider.getIfAvailable()).thenReturn(connectorCredentialProvider);
        when(m2mTokenCache.getOrFetch(ArgumentMatchers.eq("connector-m2m"), ArgumentMatchers.any()))
                .thenReturn(null);
        when(keycloakServiceObjectProvider.getIfAvailable()).thenReturn(keycloakAuthenticationService);
        when(keycloakAuthenticationService.getConnectorToken()).thenReturn("keycloak-token");

        String result = credentialUtils.getConnectorCredentials();

        assertEquals("Bearer keycloak-token", result);
    }

    @Test
    @DisplayName("getConnectorCredentials: should propagate a failed Keycloak token request instead of returning null")
    void getConnectorCredentials_keycloakFailure_throws() {
        when(connectorCredentialProviderObjectProvider.getIfAvailable()).thenReturn(null);
        when(keycloakServiceObjectProvider.getIfAvailable()).thenReturn(keycloakAuthenticationService);
        when(keycloakAuthenticationService.getConnectorToken())
                .thenThrow(new M2mTokenUnavailableException("Token request failed with HTTP 401 (invalid_client)"));

        assertThrows(M2mTokenUnavailableException.class, () -> credentialUtils.getConnectorCredentials());
    }

    @Test
    @DisplayName("getConnectorCredentials: should return null when no credential source is configured")
    void getConnectorCredentials_noSource_returnsNull() {
        when(connectorCredentialProviderObjectProvider.getIfAvailable()).thenReturn(null);
        when(keycloakServiceObjectProvider.getIfAvailable()).thenReturn(null);

        assertNull(credentialUtils.getConnectorCredentials());
    }

    @Test
    @DisplayName("invalidateCachedCredentials: should evict only the connector-m2m slot when Keycloak is not active")
    void invalidateCachedCredentials_evictsConnectorSlot() {
        when(keycloakServiceObjectProvider.getIfAvailable()).thenReturn(null);

        credentialUtils.invalidateCachedCredentials();

        verify(m2mTokenCache).invalidate("connector-m2m");
        verifyNoMoreInteractions(m2mTokenCache);
    }

    @Test
    @DisplayName("invalidateCachedCredentials: should also evict the KEYCLOAK entry in Keycloak mode")
    void invalidateCachedCredentials_evictsKeycloakEntry() {
        when(keycloakServiceObjectProvider.getIfAvailable()).thenReturn(keycloakAuthenticationService);

        credentialUtils.invalidateCachedCredentials();

        verify(m2mTokenCache).invalidate("connector-m2m");
        verify(keycloakAuthenticationService).invalidateConnectorToken();
    }
}
