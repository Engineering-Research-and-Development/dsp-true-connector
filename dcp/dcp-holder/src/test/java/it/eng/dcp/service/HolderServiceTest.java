package it.eng.dcp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import it.eng.dcp.common.audit.DcpAuditEventType;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.model.*;
import it.eng.dcp.common.service.IssuerTrustService;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
import it.eng.dcp.holder.model.CredentialStatusRecord;
import it.eng.dcp.holder.model.VerifiableCredential;
import it.eng.dcp.holder.repository.CredentialStatusRepository;
import it.eng.dcp.holder.repository.VerifiableCredentialRepository;
import it.eng.dcp.holder.service.CredentialIssuanceClient;
import it.eng.dcp.holder.service.HolderService;
import it.eng.dcp.holder.service.PresentationQueryAuthorization;
import it.eng.dcp.holder.service.PresentationRateLimiter;
import it.eng.dcp.holder.service.PresentationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HolderServiceTest {

    @Mock
    private SelfIssuedIdTokenService tokenService;

    @Mock
    private PresentationService presentationService;

    @Mock
    private PresentationRateLimiter rateLimiter;

    @Mock
    private VerifiableCredentialRepository credentialRepository;

    @Mock
    private CredentialStatusRepository credentialStatusRepository;

    @Mock
    private CredentialIssuanceClient issuanceClient;

    @Mock
    private IssuerTrustService issuerTrustService;

    @Mock
    private DcpAuditEventPublisher auditPublisher;

    private ObjectMapper mapper;

    private HolderService holderService;

    private final ParticipantContext participant = new ParticipantContext("default", "did:example:holder",
            new SigningKeyReference("eckey.p12", "alias"), List.of(), Map.of(), null, ParticipantState.ENABLED);

    @BeforeEach
    void setUp() {
        // Use real ObjectMapper instead of mock for proper JSON processing
        mapper = new ObjectMapper();
        holderService = new HolderService(
                tokenService,
                presentationService,
                rateLimiter,
                credentialRepository,
                credentialStatusRepository,
                mapper,
                issuanceClient,
                issuerTrustService,
                auditPublisher
        );
    }

    @Test
    void authorizePresentationQuery_validTokens_success() {
        // Arrange: the Verifier's Self-Issued ID Token carries the holder-issued access token
        String bearerToken = "verifier-id-token";
        String verifierDid = "did:example:verifier";
        String holderDid = "did:example:holder123";

        JWTClaimsSet idTokenClaims = new JWTClaimsSet.Builder()
                .issuer(verifierDid)
                .subject(verifierDid)
                .claim("token", "access-token")
                .build();
        JWTClaimsSet accessTokenClaims = new JWTClaimsSet.Builder()
                .issuer(holderDid)
                .subject(holderDid)
                .audience(verifierDid)
                .claim("scope", List.of("MembershipCredential"))
                .build();

        when(tokenService.validateToken(bearerToken, participant)).thenReturn(idTokenClaims);
        when(tokenService.validateAccessToken("access-token", verifierDid, participant)).thenReturn(accessTokenClaims);

        // Act
        PresentationQueryAuthorization result = holderService.authorizePresentationQuery(bearerToken, participant);

        // Assert
        assertEquals(verifierDid, result.verifierDid());
        assertEquals(holderDid, result.holderDid());
        assertSame(accessTokenClaims, result.accessTokenClaims());
        verify(tokenService).validateToken(bearerToken, participant);
        verify(tokenService).validateAccessToken("access-token", verifierDid, participant);

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.PRESENTATION_QUERY_RECEIVED, typeCaptor.getValue());
    }

    @Test
    @DisplayName("A Self-Issued ID Token without an access token in 'token' is rejected (DCP v1.0.1 §5.3.1)")
    void authorizePresentationQuery_missingAccessToken_throwsSecurityException() {
        JWTClaimsSet idTokenClaims = new JWTClaimsSet.Builder()
                .issuer("did:example:verifier")
                .subject("did:example:verifier")
                .build();
        when(tokenService.validateToken("verifier-id-token", participant)).thenReturn(idTokenClaims);

        SecurityException exception = assertThrows(SecurityException.class,
                () -> holderService.authorizePresentationQuery("verifier-id-token", participant));

        assertTrue(exception.getMessage().contains("no access token"));
        verify(tokenService, never()).validateAccessToken(any(), any(), eq(participant));
        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.TOKEN_VALIDATION_FAILED, typeCaptor.getValue());
    }

    @Test
    void authorizePresentationQuery_blankAccessToken_throwsSecurityException() {
        JWTClaimsSet idTokenClaims = new JWTClaimsSet.Builder()
                .subject("did:example:verifier")
                .claim("token", " ")
                .build();
        when(tokenService.validateToken("verifier-id-token", participant)).thenReturn(idTokenClaims);

        assertThrows(SecurityException.class, () -> holderService.authorizePresentationQuery("verifier-id-token", participant));
        verify(tokenService, never()).validateAccessToken(any(), any(), eq(participant));
    }

    @Test
    void authorizePresentationQuery_nonStringAccessToken_throwsSecurityException() {
        JWTClaimsSet idTokenClaims = new JWTClaimsSet.Builder()
                .subject("did:example:verifier")
                .claim("token", List.of("not", "a", "string"))
                .build();
        when(tokenService.validateToken("verifier-id-token", participant)).thenReturn(idTokenClaims);

        assertThrows(SecurityException.class, () -> holderService.authorizePresentationQuery("verifier-id-token", participant));
        verify(tokenService, never()).validateAccessToken(any(), any(), eq(participant));
    }

    @Test
    @DisplayName("A foreign or misbound access token is rejected")
    void authorizePresentationQuery_invalidAccessToken_throwsSecurityException() {
        JWTClaimsSet idTokenClaims = new JWTClaimsSet.Builder()
                .subject("did:example:verifier")
                .claim("token", "foreign-access-token")
                .build();
        when(tokenService.validateToken("verifier-id-token", participant)).thenReturn(idTokenClaims);
        when(tokenService.validateAccessToken("foreign-access-token", "did:example:verifier", participant))
                .thenThrow(new SecurityException("Access token was not issued by this Credential Service's holder"));

        assertThrows(SecurityException.class, () -> holderService.authorizePresentationQuery("verifier-id-token", participant));
        verify(auditPublisher, never()).publishEvent(eq(DcpAuditEventType.PRESENTATION_QUERY_RECEIVED),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void authorizePresentationQuery_invalidIdToken_throwsSecurityException() {
        when(tokenService.validateToken("bad-token", participant)).thenThrow(new SecurityException("aud claim must match verifier DID"));

        assertThrows(SecurityException.class, () -> holderService.authorizePresentationQuery("bad-token", participant));
        verify(tokenService, never()).validateAccessToken(any(), any(), eq(participant));
    }

    @Test
    void authorizePresentationQuery_nullToken_throwsSecurityException() {
        // Act & Assert
        SecurityException exception = assertThrows(SecurityException.class,
                () -> holderService.authorizePresentationQuery(null, participant));

        assertEquals("Bearer token is required", exception.getMessage());
        verify(tokenService, never()).validateToken(anyString(), eq(participant));

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.TOKEN_VALIDATION_FAILED, typeCaptor.getValue());
    }

    @Test
    void authorizePresentationQuery_blankToken_throwsSecurityException() {
        // Act & Assert
        SecurityException exception = assertThrows(SecurityException.class,
                () -> holderService.authorizePresentationQuery("   ", participant));

        assertEquals("Bearer token is required", exception.getMessage());
        verify(tokenService, never()).validateToken(anyString(), eq(participant));

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.TOKEN_VALIDATION_FAILED, typeCaptor.getValue());
    }

    @Test
    void checkRateLimit_allowed_returnsTrue() {
        // Arrange
        String holderDid = "did:example:holder123";
        when(rateLimiter.tryConsume(holderDid)).thenReturn(true);

        // Act
        boolean result = holderService.checkRateLimit(holderDid);

        // Assert
        assertTrue(result);
        verify(rateLimiter).tryConsume(holderDid);
    }

    @Test
    void checkRateLimit_exceeded_returnsFalse() {
        // Arrange
        String holderDid = "did:example:holder123";
        when(rateLimiter.tryConsume(holderDid)).thenReturn(false);

        // Act
        boolean result = holderService.checkRateLimit(holderDid);

        // Assert
        assertFalse(result);
        verify(rateLimiter).tryConsume(holderDid);
    }

    @Test
    void createPresentation_success() {
        // Arrange
        PresentationQueryMessage query = mock(PresentationQueryMessage.class);
        String holderDid = "did:example:holder123";
        PresentationResponseMessage expectedResponse = mock(PresentationResponseMessage.class);

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(holderDid)
                .claim("scope", List.of("MembershipCredential"))
                .build();
        PresentationQueryAuthorization authorization =
                new PresentationQueryAuthorization("did:example:verifier", holderDid, claims);

        when(presentationService.createPresentation(query, holderDid, claims, participant)).thenReturn(expectedResponse);
        when(query.getScope()).thenReturn(List.of("MembershipCredential"));

        // Act
        PresentationResponseMessage result = holderService.createPresentation(query, authorization, participant);

        // Assert
        assertNotNull(result);
        assertEquals(expectedResponse, result);
        verify(presentationService).createPresentation(query, holderDid, claims, participant);

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.PRESENTATION_CREATED, typeCaptor.getValue());
    }

    @Test
    void authorizeIssuer_validToken_success() {
        // Arrange
        String bearerToken = "valid-token";
        String issuerDid = "did:example:issuer123";
        String holderDid = "did:example:holder123";

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuerDid)
                .claim("token", "holder-access-token")
                .build();
        JWTClaimsSet accessTokenClaims = new JWTClaimsSet.Builder()
                .issuer(holderDid)
                .subject(holderDid)
                .audience(issuerDid)
                .build();

        when(tokenService.validateToken(bearerToken, participant)).thenReturn(claims);
        when(tokenService.validateAccessToken("holder-access-token", issuerDid, participant)).thenReturn(accessTokenClaims);

        // Act
        String result = holderService.authorizeIssuer(bearerToken, participant);

        // Assert
        assertEquals(issuerDid, result);
        verify(tokenService).validateAccessToken("holder-access-token", issuerDid, participant);
        verify(tokenService).validateToken(bearerToken, participant);

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.CREDENTIAL_MESSAGE_RECEIVED, typeCaptor.getValue());
    }

    @Test
    void authorizeIssuer_missingAccessToken_throwsSecurityException() {
        String issuerDid = "did:example:issuer123";
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuerDid).build();
        when(tokenService.validateToken("valid-token", participant)).thenReturn(claims);

        assertThrows(SecurityException.class, () -> holderService.authorizeIssuer("valid-token", participant));

        verify(tokenService, never()).validateAccessToken(any(), any(), eq(participant));
    }

    @Test
    void authorizeIssuer_invalidAccessToken_throwsSecurityException() {
        String issuerDid = "did:example:issuer123";
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuerDid)
                .claim("token", "invalid-holder-access-token")
                .build();
        when(tokenService.validateToken("valid-token", participant)).thenReturn(claims);
        when(tokenService.validateAccessToken("invalid-holder-access-token", issuerDid, participant))
                .thenThrow(new SecurityException("Access token audience does not match"));

        assertThrows(SecurityException.class, () -> holderService.authorizeIssuer("valid-token", participant));

        verify(tokenService).validateAccessToken("invalid-holder-access-token", issuerDid, participant);
    }

    @Test
    void authorizeIssuer_nullToken_throwsSecurityException() {
        // Act & Assert
        SecurityException exception = assertThrows(SecurityException.class,
                () -> holderService.authorizeIssuer(null, participant));

        assertEquals("Bearer token is required", exception.getMessage());
        verify(tokenService, never()).validateToken(anyString(), eq(participant));

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.TOKEN_VALIDATION_FAILED, typeCaptor.getValue());
    }

    @Test
    void authorizeIssuer_missingIssuerClaim_throwsSecurityException() {
        // Arrange
        String bearerToken = "valid-token";
        JWTClaimsSet claims = new JWTClaimsSet.Builder().build();

        when(tokenService.validateToken(bearerToken, participant)).thenReturn(claims);

        // Act & Assert
        SecurityException exception = assertThrows(SecurityException.class,
                () -> holderService.authorizeIssuer(bearerToken, participant));

        assertEquals("Invalid token: missing issuer claim", exception.getMessage());

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.TOKEN_VALIDATION_FAILED, typeCaptor.getValue());
    }

    @Test
    void processIssuedCredentials_emptyCredentials_throwsException() {
        // Arrange
        CredentialMessage msg = CredentialMessage.Builder.newInstance()
                .status("ISSUED")
                .issuerPid("issuer-123")
                .holderPid("did:example:holder")
                .credentials(List.of(CredentialMessage.CredentialContainer.Builder.newInstance()
                        .credentialType("test")
                        .format("jwt")
                        .payload("test")
                        .build()))
                .build();

        // Clear credentials to make it empty (validation passes during build but we test the service check)
        msg.getCredentials().clear();

        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processIssuedCredentials(msg, "did:example:issuer", participant));

        assertEquals("ISSUED status requires non-empty credentials array", exception.getMessage());
    }

    @Test
    void processIssuedCredentials_nullCredentials_throwsException() {
        // Arrange - Create a mock message since builder validation prevents null credentials
        CredentialMessage msg = mock(CredentialMessage.class);
        when(msg.getCredentials()).thenReturn(null);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processIssuedCredentials(msg, "did:example:issuer", participant));

        assertEquals("ISSUED status requires non-empty credentials array", exception.getMessage());
    }

    @Test
    void processIssuedCredentials_untrustedIssuer_credentialSkipped() {
        // Arrange - a minimal valid JWT so processCredentialContainer returns non-null
        // We use a mock CredentialMessage that bypasses builder validation
        CredentialMessage msg = mock(CredentialMessage.class);
        CredentialMessage.CredentialContainer container = mock(CredentialMessage.CredentialContainer.class);
        when(msg.getCredentials()).thenReturn(List.of(container));
        when(container.getCredentialType()).thenReturn("MembershipCredential");
        when(container.getFormat()).thenReturn(null); // null format → processCredentialContainer returns null → skipped

        // issuerTrustService should never be consulted when vc is null (format missing)
        HolderService.CredentialReceptionResult result = holderService.processIssuedCredentials(msg, "did:example:issuer", participant);

        assertEquals(0, result.getSavedCount());
        assertEquals(1, result.getSkippedCount());
        verify(issuerTrustService, never()).isTrusted(anyString(), anyString());
        verify(credentialRepository, never()).save(any());
    }

    @Test
    void processIssuedCredentials_untrustedIssuer_credentialRejectedBeforeSave() {
        // Arrange - issuer is explicitly not trusted
        when(issuerTrustService.isTrusted(anyString(), anyString())).thenReturn(false);

        // Build a minimal VC 1.1 JWT so processCredentialContainer returns a non-null VC
        // and the trust check is actually reached
        String vcJwt = buildMinimalVcJwt("did:example:issuer", "did:example:holder", "MembershipCredential");

        CredentialMessage msg = CredentialMessage.Builder.newInstance()
                .status("ISSUED")
                .issuerPid("issuer-123")
                .holderPid("did:example:holder")
                .credentials(List.of(CredentialMessage.CredentialContainer.Builder.newInstance()
                        .credentialType("MembershipCredential")
                        .format("jwt")
                        .payload(vcJwt)
                        .build()))
                .build();

        HolderService.CredentialReceptionResult result =
                holderService.processIssuedCredentials(msg, "did:example:issuer", participant);

        assertEquals(0, result.getSavedCount());
        assertEquals(1, result.getSkippedCount());
        verify(issuerTrustService).isTrusted(eq("MembershipCredential"), eq("did:example:issuer"));
        verify(credentialRepository, never()).save(any());

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher, atLeast(1)).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        List<DcpAuditEventType> published = typeCaptor.getAllValues();
        assertTrue(published.contains(DcpAuditEventType.CREDENTIAL_UNTRUSTED_ISSUER));
        assertTrue(published.contains(DcpAuditEventType.CREDENTIALS_PROCESSED));
    }

    @Test
    void processIssuedCredentials_trustedIssuer_credentialSavedAndBatchEventPublished() {
        // Arrange
        when(issuerTrustService.isTrusted(anyString(), anyString())).thenReturn(true);

        String vcJwt = buildMinimalVcJwt("did:example:issuer", "did:example:holder", "MembershipCredential");
        CredentialMessage msg = CredentialMessage.Builder.newInstance()
                .status("ISSUED")
                .issuerPid("issuer-123")
                .holderPid("did:example:holder")
                .credentials(List.of(CredentialMessage.CredentialContainer.Builder.newInstance()
                        .credentialType("MembershipCredential")
                        .format("jwt")
                        .payload(vcJwt)
                        .build()))
                .build();

        // Act
        HolderService.CredentialReceptionResult result =
                holderService.processIssuedCredentials(msg, "did:example:issuer", participant);

        // Assert
        assertEquals(1, result.getSavedCount());
        assertEquals(0, result.getSkippedCount());
        ArgumentCaptor<VerifiableCredential> credentialCaptor = ArgumentCaptor.forClass(VerifiableCredential.class);
        verify(credentialRepository).save(credentialCaptor.capture());
        assertEquals(participant.id(), credentialCaptor.getValue().getParticipantContextId());

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher, atLeast(2)).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        List<DcpAuditEventType> published = typeCaptor.getAllValues();
        assertTrue(published.contains(DcpAuditEventType.CREDENTIAL_SAVED));
        assertTrue(published.contains(DcpAuditEventType.CREDENTIALS_PROCESSED));
    }

    @Test
    @DisplayName("A rejection without credentials, reason or holderPid (DCP §6.5.1) is recorded")
    void processRejectedCredentials_minimalSpecMessage_recorded() throws Exception {
        CredentialMessage msg = new ObjectMapper().readValue("""
                { "@context": [ "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld" ], "type": "CredentialMessage",
                  "issuerPid": "issuerPid", "status": "REJECTED" }
                """, CredentialMessage.class);

        holderService.processRejectedCredentials(msg, participant);

        ArgumentCaptor<CredentialStatusRecord> captor = ArgumentCaptor.forClass(CredentialStatusRecord.class);
        verify(credentialStatusRepository).save(captor.capture());
        assertEquals(CredentialStatus.REJECTED, captor.getValue().getStatus());
        assertEquals(participant.id(), captor.getValue().getParticipantContextId());
        assertEquals("issuerPid", captor.getValue().getIssuerPid());
        assertNull(captor.getValue().getRejectionReason());
    }

    @Test
    void processRejectedCredentials_success() {
        // Arrange
        String requestId = "req-123";
        CredentialMessage msg = CredentialMessage.Builder.newInstance()
                .status("REJECTED")
                .issuerPid(requestId)
                .holderPid("did:example:holder")
                .rejectionReason("Test rejection")
                .credentials(List.of(CredentialMessage.CredentialContainer.Builder.newInstance()
                        .credentialType("test")
                        .format("jwt")
                        .payload("test")
                        .build()))
                .build();

        // Act
        HolderService.CredentialReceptionResult result = holderService.processRejectedCredentials(msg, participant);

        // Assert
        assertNotNull(result);
        assertEquals(0, result.getSavedCount());
        assertEquals(0, result.getSkippedCount());
        assertFalse(result.hasSkipped());
        assertFalse(result.isEmpty());

        ArgumentCaptor<CredentialStatusRecord> captor = ArgumentCaptor.forClass(CredentialStatusRecord.class);
        verify(credentialStatusRepository).save(captor.capture());

        CredentialStatusRecord saved = captor.getValue();
        assertEquals(CredentialStatus.REJECTED, saved.getStatus());
        assertEquals("Test rejection", saved.getRejectionReason());

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.CREDENTIAL_REJECTED_BY_ISSUER, typeCaptor.getValue());
    }

    @Test
    void processCredentialOffer_validOffer_success() {
        // Arrange
        CredentialOfferMessage.CredentialObject credential1 = CredentialOfferMessage.CredentialObject.Builder.newInstance()
                .id("membership-credential-1")
                .credentialType("MembershipCredential")
                .build();

        CredentialOfferMessage offer = CredentialOfferMessage.Builder.newInstance()
                .issuer("did:web:issuer.example.com")
                .offeredCredentials(List.of(credential1))
                .issuer("did:example:issuer123")
                .build();

        // Act
        boolean result = holderService.processCredentialOffer(offer, participant);

        // Assert
        assertTrue(result);

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.CREDENTIAL_OFFER_RECEIVED, typeCaptor.getValue());
    }

    @Test
    void processCredentialOffer_nullOffer_throwsException() {
        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processCredentialOffer(null, participant));

        assertEquals("offeredCredentials must be provided and non-empty", exception.getMessage());
    }

    @Test
    void processCredentialOffer_emptyOfferedCredentials_throwsException() {
        // Arrange - Use mock since builder validation prevents empty credentials
        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getCredentialObjects()).thenReturn(Collections.emptyList());

        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processCredentialOffer(offer, participant));

        assertEquals("offeredCredentials must be provided and non-empty", exception.getMessage());
    }

    @Test
    void processCredentialOffer_nullIssuer_throwsException() {
        // Arrange - Use mock since builder validation requires issuer
        CredentialOfferMessage.CredentialObject credential = CredentialOfferMessage.CredentialObject.Builder.newInstance()
                .id("membership-credential-1")
                .credentialType("MembershipCredential")
                .build();

        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getCredentialObjects()).thenReturn(List.of(credential));
        when(offer.getIssuer()).thenReturn(null);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processCredentialOffer(offer, participant));

        assertEquals("issuer must be provided", exception.getMessage());
    }

    @Test
    void processCredentialOffer_emptyIssuer_throwsException() {
        // Arrange - Use mock since builder validation requires issuer
        CredentialOfferMessage.CredentialObject credential = CredentialOfferMessage.CredentialObject.Builder.newInstance()
                .id("membership-credential-1")
                .credentialType("MembershipCredential")
                .build();

        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getCredentialObjects()).thenReturn(List.of(credential));
        when(offer.getIssuer()).thenReturn("   ");

        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processCredentialOffer(offer, participant));

        assertEquals("issuer must be provided", exception.getMessage());
    }

    @Test
    void processCredentialOffer_sparseCredentials_resolvesFromMetadata() {
        // Arrange - Create a sparse credential (only id, no credentialType)
        CredentialOfferMessage.CredentialObject sparseCredential = mock(CredentialOfferMessage.CredentialObject.class);
        when(sparseCredential.getId()).thenReturn("cred-123");
        when(sparseCredential.getCredentialType()).thenReturn(null); // Sparse - missing credentialType

        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getIssuer()).thenReturn("did:web:issuer.example.com");
        when(offer.getCredentialObjects()).thenReturn(List.of(sparseCredential));

        // Mock issuer metadata response
        IssuerMetadata.CredentialObject fullCredential =
            IssuerMetadata.CredentialObject.Builder.newInstance()
                .id("cred-123")
                .credentialType("MembershipCredential")
                .profile("vc10-sl2021/jwt")
                .bindingMethods(List.of("did:web"))
                .build();

        IssuerMetadata metadata =
            IssuerMetadata.Builder.newInstance()
                .issuer("did:web:issuer.example.com")
                .credentialsSupported(List.of(fullCredential))
                .build();

        when(issuerTrustService.isTrustedIssuer("did:web:issuer.example.com")).thenReturn(true);
        when(issuanceClient.getIssuerMetadataOf("did:web:issuer.example.com", participant)).thenReturn(metadata);

        // Act
        boolean result = holderService.processCredentialOffer(offer, participant);

        // Assert
        assertTrue(result);
        verify(issuanceClient).getIssuerMetadataOf("did:web:issuer.example.com", participant);
    }

    @Test
    void processCredentialOffer_sparseCredentials_notFoundInMetadata_throwsException() {
        // Arrange - Sparse credential with id not in metadata
        CredentialOfferMessage.CredentialObject sparseCredential = mock(CredentialOfferMessage.CredentialObject.class);
        when(sparseCredential.getId()).thenReturn("unknown-cred");
        when(sparseCredential.getCredentialType()).thenReturn(null);

        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getIssuer()).thenReturn("did:web:issuer.example.com");
        when(offer.getCredentialObjects()).thenReturn(List.of(sparseCredential));

        // Mock metadata with different credential
        IssuerMetadata.CredentialObject fullCredential =
            IssuerMetadata.CredentialObject.Builder.newInstance()
                .id("cred-123")
                .credentialType("MembershipCredential")
                .build();

        IssuerMetadata metadata =
            IssuerMetadata.Builder.newInstance()
                .issuer("did:web:issuer.example.com")
                .credentialsSupported(List.of(fullCredential))
                .build();

        when(issuerTrustService.isTrustedIssuer("did:web:issuer.example.com")).thenReturn(true);
        when(issuanceClient.getIssuerMetadataOf("did:web:issuer.example.com", participant)).thenReturn(metadata);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> holderService.processCredentialOffer(offer, participant));

        assertTrue(exception.getMessage().contains("not found in issuer credentialsSupported"));
    }

    @Test
    void processCredentialOffer_sparseCredentials_metadataFetchFails_throwsException() {
        // Arrange
        CredentialOfferMessage.CredentialObject sparseCredential = mock(CredentialOfferMessage.CredentialObject.class);
        when(sparseCredential.getId()).thenReturn("cred-123");
        when(sparseCredential.getCredentialType()).thenReturn(null);

        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getIssuer()).thenReturn("did:web:issuer.example.com");
        when(offer.getCredentialObjects()).thenReturn(List.of(sparseCredential));

        when(issuerTrustService.isTrustedIssuer("did:web:issuer.example.com")).thenReturn(true);
        when(issuanceClient.getIssuerMetadataOf("did:web:issuer.example.com", participant))
            .thenThrow(new RuntimeException("Network error"));

        // Act & Assert
        RuntimeException exception = assertThrows(RuntimeException.class,
                () -> holderService.processCredentialOffer(offer, participant));

        assertTrue(exception.getMessage().contains("metadata fetch failed"));
    }

    @Test
    void processCredentialOffer_mixedCredentials_resolvesOnlySparse() {
        // Arrange - Mix of sparse and full credentials
        CredentialOfferMessage.CredentialObject fullCredential =
            CredentialOfferMessage.CredentialObject.Builder.newInstance()
                .id("organization-credential-1")
                .credentialType("OrganizationCredential")
                .build();

        CredentialOfferMessage.CredentialObject sparseCredential = mock(CredentialOfferMessage.CredentialObject.class);
        when(sparseCredential.getId()).thenReturn("cred-456");
        when(sparseCredential.getCredentialType()).thenReturn(null);

        CredentialOfferMessage offer = mock(CredentialOfferMessage.class);
        when(offer.getIssuer()).thenReturn("did:web:issuer.example.com");
        when(offer.getCredentialObjects()).thenReturn(List.of(fullCredential, sparseCredential));

        // Mock metadata
        IssuerMetadata.CredentialObject metadataCredential =
            IssuerMetadata.CredentialObject.Builder.newInstance()
                .id("cred-456")
                .credentialType("MembershipCredential")
                .build();

        IssuerMetadata metadata =
            IssuerMetadata.Builder.newInstance()
                .issuer("did:web:issuer.example.com")
                .credentialsSupported(List.of(metadataCredential))
                .build();

        when(issuerTrustService.isTrustedIssuer("did:web:issuer.example.com")).thenReturn(true);
        when(issuanceClient.getIssuerMetadataOf("did:web:issuer.example.com", participant)).thenReturn(metadata);

        // Act
        boolean result = holderService.processCredentialOffer(offer, participant);

        // Assert
        assertTrue(result);
        verify(issuanceClient).getIssuerMetadataOf("did:web:issuer.example.com", participant);
    }

    // ─── helpers ──────────────────────────────────────────────────────────────

    /**
     * Produces a minimal signed VC 1.1 JWT (nested {@code vc} claim) so that
     * {@code processCredentialContainer} can parse it and return a non-null
     * {@link it.eng.dcp.holder.model.VerifiableCredential}, allowing the trust check to be reached.
     */
    private String buildMinimalVcJwt(String issuerDid, String holderDid, String credentialType) {
        try {
            var key = new ECKeyGenerator(Curve.P_256).keyID("test-key").generate();
            var claims = new JWTClaimsSet.Builder()
                    .issuer(issuerDid)
                    .subject(holderDid)
                    .claim("vc", java.util.Map.of(
                            "id", "urn:uuid:test-vc",
                            "type", java.util.List.of("VerifiableCredential", credentialType),
                            "credentialSubject", java.util.Map.of("id", holderDid),
                            "issuanceDate", "2024-01-01T00:00:00Z"
                    ))
                    .build();
            var header = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("test-key").build();
            var jwt = new SignedJWT(header, claims);
            jwt.sign(new ECDSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new RuntimeException("Failed to build test JWT", e);
        }
    }
}
