package it.eng.connector.configuration;

import it.eng.connector.integration.BaseKeycloakIntegrationTest;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.security.DcpCaller;
import it.eng.dcp.common.security.DcpCallerVerifier;
import it.eng.tools.auth.internal.InternalCallTokenIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class ZoneTokenMatrixTestSupport extends BaseKeycloakIntegrationTest {

    protected static final String VALID_DCP_TOKEN = "valid-zone-matrix-dcp-token";

    @MockitoBean
    private DcpCallerVerifier dcpCallerVerifier;

    @Autowired
    private InternalCallTokenIssuer internalCallTokenIssuer;

    @Value("${application.auth.dcp.enabled:false}")
    private boolean dspDcpAuthenticationEnabled;

    private String uiToken;
    private String platformToken;

    @BeforeEach
    void stubDcpVerifier() throws Exception {
        if (uiToken == null) {
            uiToken = superAdminAccessToken();
            platformToken = connectorAccessToken();
        }
        when(dcpCallerVerifier.verify(anyString(), any(ParticipantContext.class)))
                .thenThrow(new SecurityException("invalid token"));
        when(dcpCallerVerifier.verify(eq(VALID_DCP_TOKEN), any(ParticipantContext.class)))
                .thenAnswer(invocation -> new DcpCaller("did:web:holder", invocation.getArgument(1), Map.of(), List.of()));
    }

    @ParameterizedTest(name = "{1} credential on {0} zone")
    @MethodSource("zoneTokenMatrix")
    void credentialAuthenticatesOnlyInItsZone(Zone zone, Credential credential) throws Exception {
        MockHttpServletRequestBuilder request = requestFor(zone);
        authorizationHeader(credential).ifPresent(value -> request.header(HttpHeaders.AUTHORIZATION, value));

        ResultActions result = mockMvc.perform(request);
        if (isAccepted(zone, credential)) {
            result.andExpect(status().is(allOf(not(401), not(403))));
        } else {
            result.andExpect(status().isUnauthorized());
        }

    }

    @Test
    @DisplayName("A DCP token with a different audience is rejected for the routed participant")
    void mismatchedAudienceGetsUnauthorized() throws Exception {
        String wrongAudienceToken = "token-with-another-audience";
        mockMvc.perform(get("/issuer/metadata")
                        .header(HttpHeaders.AUTHORIZATION, bearerToken(wrongAudienceToken)))
                .andExpect(status().isUnauthorized());

        ArgumentCaptor<ParticipantContext> participant = ArgumentCaptor.forClass(ParticipantContext.class);
        verify(dcpCallerVerifier).verify(eq(wrongAudienceToken), participant.capture());
        assertEquals("did:web:localhost%3A8080:dcp-on", participant.getValue().did());
    }

    @SuppressWarnings("unused")
    static Stream<Arguments> zoneTokenMatrix() {
        return Stream.of(Zone.values())
                .flatMap(zone -> Stream.of(Credential.values())
                        .map(credential -> Arguments.of(zone, credential)));
    }

    private static MockHttpServletRequestBuilder requestFor(Zone zone) {
        return switch (zone) {
            case INTERNAL -> get("/internal/zone-matrix-probe");
            case ADMIN -> get("/api/v1/properties/");
            case DSP -> post("/" + TENANT_ID + "/catalog/request")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}");
            case DCP -> get("/issuer/metadata");
        };
    }

    private Optional<String> authorizationHeader(Credential credential) throws Exception {
        return switch (credential) {
            case UI -> Optional.of(bearerToken(uiToken));
            case PLATFORM -> Optional.of(bearerToken(platformToken));
            case INTERNAL_CALL -> Optional.of(internalCallTokenIssuer.authorizationHeader(TENANT_ID));
            case DCP -> Optional.of(bearerToken(VALID_DCP_TOKEN));
            case NONE -> Optional.empty();
        };
    }

    private boolean isAccepted(Zone zone, Credential credential) {
        return switch (credential) {
            case UI -> zone == Zone.ADMIN;
            case PLATFORM -> zone == Zone.DSP && !dspDcpAuthenticationEnabled;
            case INTERNAL_CALL -> zone == Zone.INTERNAL;
            case DCP -> zone == Zone.DCP || (zone == Zone.DSP && dspDcpAuthenticationEnabled);
            case NONE -> false;
        };
    }

    enum Zone {
        INTERNAL,
        ADMIN,
        DSP,
        DCP
    }

    enum Credential {
        UI,
        PLATFORM,
        INTERNAL_CALL,
        DCP,
        NONE
    }
}
