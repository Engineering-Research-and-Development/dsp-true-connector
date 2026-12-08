package it.eng.connector.dcp;

import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.PathParticipantContextResolver;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.tools.service.TenantContextHolder;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests request-scoped connector tenant attribution for DCP routes.
 */
@ExtendWith(MockitoExtension.class)
class TenantParticipantContextFilterTest {

    @Mock
    private ParticipantContextResolver resolver;

    @Mock
    private ParticipantContextProvider provider;

    private TenantParticipantContextFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        TenantContextHolder.clear();
        filter = new TenantParticipantContextFilter(resolver, provider);
        request = new MockHttpServletRequest("GET", "/tenant-a/dcp/presentations/query");
        response = new MockHttpServletResponse();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("an enabled participant sets tenant context during the request and clears it afterward")
    void enabledParticipantSetsAndClearsTenantContext() throws Exception {
        when(resolver.resolve(request)).thenReturn(Optional.of("tenant-a"));
        when(provider.findEnabled("tenant-a")).thenReturn(Optional.of(participant("tenant-a")));
        AtomicReference<String> tenantDuringRequest = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> tenantDuringRequest.set(TenantContextHolder.getTenantId()));

        assertEquals("tenant-a", tenantDuringRequest.get());
        assertNull(TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("an unknown or disabled participant does not set tenant context")
    void unusableParticipantLeavesTenantContextUnset() throws Exception {
        when(resolver.resolve(request)).thenReturn(Optional.of("tenant-a"));
        when(provider.findEnabled("tenant-a")).thenReturn(Optional.empty());
        TenantContextHolder.setTenantId("stale-tenant");
        AtomicReference<String> tenantDuringRequest = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> tenantDuringRequest.set(TenantContextHolder.getTenantId()));

        assertNull(tenantDuringRequest.get());
        assertNull(TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("an unresolved path bypasses tenant lookup")
    void unresolvedPathBypassesTenantLookup() throws Exception {
        when(resolver.resolve(request)).thenReturn(Optional.empty());
        AtomicReference<String> tenantDuringRequest = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> tenantDuringRequest.set(TenantContextHolder.getTenantId()));

        assertNull(tenantDuringRequest.get());
        verify(provider, never()).findEnabled("tenant-a");
    }

    @Test
    @DisplayName("a Holder administration request preserves the tenant set by API authentication")
    void holderAdministrationRequestPreservesAuthenticatedTenantContext() throws Exception {
        request = new MockHttpServletRequest("GET", "/api/did");
        filter = new TenantParticipantContextFilter(
                new TenantParticipantContextResolver(
                        new PathParticipantContextResolver(Set.of("dcp", "issuer"), Set.of()),
                        List.of("/api/did/**")),
                provider);
        TenantContextHolder.setTenantId("tenant-a");
        AtomicReference<String> tenantDuringRequest = new AtomicReference<>();

        filter.doFilter(request, response,
                (servletRequest, servletResponse) -> tenantDuringRequest.set(TenantContextHolder.getTenantId()));

        assertEquals("tenant-a", tenantDuringRequest.get());
        verify(provider, never()).findEnabled("tenant-a");
    }

    @Test
    @DisplayName("tenant context is cleared when downstream request processing fails")
    void downstreamFailureStillClearsTenantContext() {
        when(resolver.resolve(request)).thenReturn(Optional.of("tenant-a"));
        when(provider.findEnabled("tenant-a")).thenReturn(Optional.of(participant("tenant-a")));

        assertThrows(ServletException.class, () -> filter.doFilter(request, response,
                (servletRequest, servletResponse) -> {
                    throw new ServletException("request failed");
                }));

        assertNull(TenantContextHolder.getTenantId());
    }

    private static ParticipantContext participant(String id) {
        return new ParticipantContext(id, "did:web:connector.example:" + id,
                new SigningKeyReference("dcp-signing.p12", "dcp-signing"),
                List.of(), Map.of(), null, ParticipantState.ENABLED);
    }
}
