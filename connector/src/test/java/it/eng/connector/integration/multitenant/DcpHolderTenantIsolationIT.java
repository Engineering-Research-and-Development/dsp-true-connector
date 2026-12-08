package it.eng.connector.integration.multitenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import it.eng.dcp.common.model.CredentialStatus;
import it.eng.dcp.common.model.ProfileId;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.service.IssuerTrustService;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
import it.eng.dcp.holder.model.CredentialStatusRecord;
import it.eng.dcp.holder.model.VerifiableCredential;
import it.eng.dcp.holder.model.VerifiablePresentation;
import it.eng.dcp.holder.repository.CredentialStatusRepository;
import it.eng.dcp.holder.repository.VerifiableCredentialRepository;
import it.eng.dcp.holder.service.VerifiablePresentationSigner;
import it.eng.tools.model.Tenant;
import it.eng.tools.service.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration coverage for tenant-scoped DCP Holder routes.
 */
@TestPropertySource(properties = "dcp.participant.resolver=path")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
class DcpHolderTenantIsolationIT extends AbstractTenantIsolationIT {

    private static final String DISABLED_TENANT = "dcp-disabled-route-tenant";
    private static final String HOLDER_DID = "did:web:holder.example";
    private static final String VERIFIER_DID = "did:web:verifier.example";
    private static final String VERIFIER_TOKEN = "verifier-id-token";
    private static final String HOLDER_ACCESS_TOKEN = "holder-access-token";
    private static final String CREDENTIAL_A_ID = "urn:uuid:dcp-tenant-a-credential";
    private static final String CREDENTIAL_B_ID = "urn:uuid:dcp-tenant-b-credential";
    private static final String ISSUER_DID = "did:web:issuer.example";
    private static final String ISSUER_TOKEN = "issuer-id-token";
    private static final String ISSUER_ACCESS_TOKEN = "issuer-access-token";
    private static final String SHARED_REQUEST_ID = "shared-issuer-request";
    private static final String TYPE_SCOPE = "org.eclipse.dspace.dcp.vc.type:MembershipCredential";
    private static final String ID_SCOPE_B = "org.eclipse.dspace.dcp.vc.id:" + CREDENTIAL_B_ID;

    private static final String PRESENTATION_QUERY = """
            {"@context":["https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"],
             "type":"PresentationQueryMessage",
             "scope":["%s"]}
            """;

    @MockitoBean
    private SelfIssuedIdTokenService selfIssuedIdTokenService;

    @MockitoBean
    private IssuerTrustService issuerTrustService;

    @MockitoBean
    private VerifiablePresentationSigner verifiablePresentationSigner;

    @Autowired
    private VerifiableCredentialRepository credentialRepository;

    @Autowired
    private CredentialStatusRepository credentialStatusRepository;

    @AfterEach
    void removePresentationCredentials() {
        credentialRepository.deleteById(CREDENTIAL_A_ID);
        credentialRepository.deleteById(CREDENTIAL_B_ID);
        credentialStatusRepository.findByParticipantContextIdAndRequestId(TENANT_A, SHARED_REQUEST_ID)
                .ifPresent(record -> credentialStatusRepository.deleteById(record.getId()));
        credentialStatusRepository.findByParticipantContextIdAndRequestId(TENANT_B, SHARED_REQUEST_ID)
                .ifPresent(record -> credentialStatusRepository.deleteById(record.getId()));
    }

    @Test
    @DisplayName("An enabled participant route reaches the Holder before token validation")
    void routedPresentationQueryWithoutToken_isUnauthorized() throws Exception {
        mockMvc.perform(post("/" + TENANT_A + "/dcp/presentations/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(presentationQuery(TYPE_SCOPE)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("An unknown participant route gets 404 before token validation")
    void unknownParticipantRouteWithoutToken_isNotFound() throws Exception {
        mockMvc.perform(post("/unknown-tenant/dcp/presentations/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(presentationQuery(TYPE_SCOPE)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("A disabled participant route gets 404 before token validation")
    void disabledParticipantRouteWithoutToken_isNotFound() throws Exception {
        try {
            tenantRepository.save(Tenant.Builder.newInstance()
                    .id(DISABLED_TENANT)
                    .name("Disabled isolation tenant")
                    .participantId("urn:connector:" + DISABLED_TENANT)
                    .bucketName(s3Properties.getBucketName())
                    .enabled(false)
                    .build());

            mockMvc.perform(post("/" + DISABLED_TENANT + "/dcp/presentations/query")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(presentationQuery(TYPE_SCOPE)))
                    .andExpect(status().isNotFound());
        } finally {
            tenantRepository.deleteById(DISABLED_TENANT);
        }
    }

    @Test
    @DisplayName("A Holder admin API request resolves the caller's tenant participant")
    void holderAdminRequestUsesAuthenticatedTenant() throws Exception {
        mockMvc.perform(post("/api/v1/dcp/credentials/request")
                        .with(adminOf(TENANT_A))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("A tenant admin cannot delegate Holder administration to another tenant")
    void holderAdminRequestCannotSelectAnotherTenant() throws Exception {
        mockMvc.perform(get("/api/did")
                        .with(adminOf(TENANT_A))
                        .header(TenantContextHolder.HEADER_X_TENANT_ID, TENANT_B))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("A type-scope query returns only the routed tenant's holder credentials")
    void typeScopeQueryReturnsOnlyRoutedTenantCredentials() throws Exception {
        seedPresentationCredentials();
        stubPresentationAuthorization(TYPE_SCOPE);
        when(verifiablePresentationSigner.sign(any(VerifiablePresentation.class), eq("jwt"),
                any(ParticipantContext.class))).thenReturn("signed-presentation");
        ArgumentCaptor<VerifiablePresentation> presentationCaptor =
                ArgumentCaptor.forClass(VerifiablePresentation.class);

        mockMvc.perform(post("/" + TENANT_A + "/dcp/presentations/query")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + VERIFIER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(presentationQuery(TYPE_SCOPE)))
                .andExpect(status().isOk());

        verify(verifiablePresentationSigner).sign(presentationCaptor.capture(), eq("jwt"),
                any(ParticipantContext.class));
        assertEquals(List.of(CREDENTIAL_A_ID), presentationCaptor.getValue().getCredentialIds());
    }

    @Test
    @DisplayName("An ID scope cannot read another tenant's credential")
    void idScopeCannotReadAnotherTenantsCredential() throws Exception {
        seedPresentationCredentials();
        stubPresentationAuthorization(ID_SCOPE_B);

        MvcResult result = mockMvc.perform(post("/" + TENANT_A + "/dcp/presentations/query")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + VERIFIER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(presentationQuery(ID_SCOPE_B)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode response = jsonMapper.readTree(result.getResponse().getContentAsString());
        assertTrue(response.path("presentation").isEmpty());
        verify(verifiablePresentationSigner, never()).sign(any(VerifiablePresentation.class), anyString(),
                any(ParticipantContext.class));
    }

    @Test
    @DisplayName("A verifier token rejected for the routed participant gets 401")
    void verifierTokenRejectedForRoutedParticipant_isUnauthorized() throws Exception {
        when(selfIssuedIdTokenService.validateToken(eq(VERIFIER_TOKEN), any(ParticipantContext.class)))
                .thenThrow(new SecurityException("Token audience mismatch"));

        mockMvc.perform(post("/" + TENANT_B + "/dcp/presentations/query")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + VERIFIER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(presentationQuery(TYPE_SCOPE)))
                .andExpect(status().isUnauthorized());

        ArgumentCaptor<ParticipantContext> participantCaptor = ArgumentCaptor.forClass(ParticipantContext.class);
        verify(selfIssuedIdTokenService).validateToken(eq(VERIFIER_TOKEN), participantCaptor.capture());
        assertEquals(TENANT_B, participantCaptor.getValue().id());
        verify(verifiablePresentationSigner, never()).sign(any(VerifiablePresentation.class), anyString(),
                any(ParticipantContext.class));
    }

    @Test
    @DisplayName("Credential delivery and status updates are stored under their routed participants")
    void credentialDeliveryAndStatusUpdatesUseRoutedParticipant() throws Exception {
        stubIssuerAuthorization();

        mockMvc.perform(post("/" + TENANT_A + "/dcp/credentials")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ISSUER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(issuedCredentialMessage(credentialJwt(CREDENTIAL_A_ID, HOLDER_DID),
                                "issuer-pid-a")))
                .andExpect(status().isOk());

        mockMvc.perform(post("/" + TENANT_B + "/dcp/credentials")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ISSUER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rejectedCredentialMessage("issuer-pid-b")))
                .andExpect(status().isOk());

        VerifiableCredential storedCredential = credentialRepository.findById(CREDENTIAL_A_ID).orElseThrow();
        assertEquals(TENANT_A, storedCredential.getParticipantContextId());
        assertTrue(credentialRepository.findById(CREDENTIAL_B_ID).isEmpty());

        CredentialStatusRecord tenantAStatus = credentialStatusRepository
                .findByParticipantContextIdAndRequestId(TENANT_A, SHARED_REQUEST_ID).orElseThrow();
        CredentialStatusRecord tenantBStatus = credentialStatusRepository
                .findByParticipantContextIdAndRequestId(TENANT_B, SHARED_REQUEST_ID).orElseThrow();
        assertEquals(CredentialStatus.ISSUED, tenantAStatus.getStatus());
        assertEquals(TENANT_A, tenantAStatus.getParticipantContextId());
        assertEquals(CredentialStatus.REJECTED, tenantBStatus.getStatus());
        assertEquals(TENANT_B, tenantBStatus.getParticipantContextId());

        ArgumentCaptor<ParticipantContext> participantCaptor = ArgumentCaptor.forClass(ParticipantContext.class);
        verify(selfIssuedIdTokenService, times(2))
                .validateToken(eq(ISSUER_TOKEN), participantCaptor.capture());
        assertEquals(Set.of(TENANT_A, TENANT_B), participantCaptor.getAllValues().stream()
                .map(ParticipantContext::id).collect(Collectors.toSet()));
    }

    private void seedPresentationCredentials() {
        credentialRepository.save(testCredential(TENANT_A, CREDENTIAL_A_ID));
        credentialRepository.save(testCredential(TENANT_B, CREDENTIAL_B_ID));
    }

    private void stubPresentationAuthorization(String authorizedScope) {
        JWTClaimsSet verifierClaims = new JWTClaimsSet.Builder()
                .issuer(VERIFIER_DID)
                .subject(VERIFIER_DID)
                .claim("token", HOLDER_ACCESS_TOKEN)
                .build();
        JWTClaimsSet accessTokenClaims = new JWTClaimsSet.Builder()
                .issuer(HOLDER_DID)
                .subject(HOLDER_DID)
                .audience(VERIFIER_DID)
                .claim("scope", List.of(authorizedScope))
                .build();
        when(selfIssuedIdTokenService.validateToken(eq(VERIFIER_TOKEN), any(ParticipantContext.class)))
                .thenReturn(verifierClaims);
        when(selfIssuedIdTokenService.validateAccessToken(eq(HOLDER_ACCESS_TOKEN), eq(VERIFIER_DID),
                any(ParticipantContext.class))).thenReturn(accessTokenClaims);
    }

    private void stubIssuerAuthorization() {
        JWTClaimsSet issuerClaims = new JWTClaimsSet.Builder()
                .issuer(ISSUER_DID)
                .subject(ISSUER_DID)
                .claim("token", ISSUER_ACCESS_TOKEN)
                .build();
        when(selfIssuedIdTokenService.validateToken(eq(ISSUER_TOKEN), any(ParticipantContext.class)))
                .thenReturn(issuerClaims);
        when(selfIssuedIdTokenService.validateAccessToken(eq(ISSUER_ACCESS_TOKEN), eq(ISSUER_DID),
                any(ParticipantContext.class))).thenReturn(new JWTClaimsSet.Builder().build());
        when(issuerTrustService.isTrusted("MembershipCredential", ISSUER_DID)).thenReturn(true);
    }

    private static VerifiableCredential testCredential(String participantContextId, String id) {
        return VerifiableCredential.Builder.newInstance()
                .participantContextId(participantContextId)
                .id(id)
                .holderDid(HOLDER_DID)
                .credentialType("MembershipCredential")
                .profileId(ProfileId.VC11_SL2021_JWT)
                .build();
    }

    private static String presentationQuery(String scope) {
        return PRESENTATION_QUERY.formatted(scope);
    }

    private static String issuedCredentialMessage(String credentialJwt, String issuerPid) {
        return """
                {"@context":["https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"],
                 "type":"CredentialMessage",
                 "issuerPid":"%s",
                 "requestId":"%s",
                 "holderPid":"%s",
                 "status":"ISSUED",
                 "credentials":[{"credentialType":"MembershipCredential","format":"jwt","payload":"%s"}]}
                """.formatted(issuerPid, SHARED_REQUEST_ID, HOLDER_DID, credentialJwt);
    }

    private static String rejectedCredentialMessage(String issuerPid) {
        return """
                {"@context":["https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"],
                 "type":"CredentialMessage",
                 "issuerPid":"%s",
                 "requestId":"%s",
                 "holderPid":"%s",
                 "status":"REJECTED",
                 "rejectionReason":"test rejection"}
                """.formatted(issuerPid, SHARED_REQUEST_ID, HOLDER_DID);
    }

    private static String credentialJwt(String credentialId, String holderDid) {
        try {
            ECKey key = new ECKeyGenerator(Curve.P_256).keyID("tenant-isolation-key").generate();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(ISSUER_DID)
                    .subject(holderDid)
                    .claim("vc", Map.of(
                            "id", credentialId,
                            "type", List.of("VerifiableCredential", "MembershipCredential"),
                            "credentialSubject", Map.of("id", holderDid),
                            "issuanceDate", "2024-01-01T00:00:00Z"))
                    .build();
            SignedJWT signedJwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("tenant-isolation-key").build(), claims);
            signedJwt.sign(new ECDSASigner(key));
            return signedJwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not build test credential JWT", e);
        }
    }
}
