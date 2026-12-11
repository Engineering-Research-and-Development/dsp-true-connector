package it.eng.dcp.issuer.service;

import com.nimbusds.jwt.JWTClaimsSet;
import it.eng.dcp.common.audit.DcpAuditEventType;
import it.eng.dcp.common.model.CredentialRequest;
import it.eng.dcp.common.model.CredentialRequestMessage;
import it.eng.dcp.common.model.IssuerMetadata;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.repository.CredentialRequestRepository;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IssuerServiceTest {
    @Mock
    private JWTClaimsSet jwtClaimsSet;
    @Mock
    private SelfIssuedIdTokenService tokenService;
    @Mock
    private IssuerIdentity issuerIdentity;
    @Mock
    private CredentialRequestRepository requestRepository;
    @Mock
    private CredentialMetadataService credentialMetadataService;
    @Mock
    private DcpAuditEventPublisher auditPublisher;

    @InjectMocks
    private IssuerService issuerService;

    // --- authorizeRequest ---
    @Test
    void authorizeRequest_success() {
        String token = "token";
        when(tokenService.validateToken(eq(token), any())).thenReturn(jwtClaimsSet);
        JWTClaimsSet result = issuerService.authorizeRequest(token, null);
        assertSame(jwtClaimsSet, result);
    }

    @Test
    void authorizeRequest_nullToken_throws() {
        SecurityException ex = assertThrows(SecurityException.class, () -> issuerService.authorizeRequest(null, null));
        assertTrue(ex.getMessage().contains("Bearer token is required"));

        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.TOKEN_VALIDATION_FAILED, typeCaptor.getValue());
    }

    // --- createCredentialRequest ---
    @Test
    void createCredentialRequest_success() throws Exception {
        ParticipantContext participant = mock(ParticipantContext.class);
        when(participant.id()).thenReturn("participant-a");
        when(issuerIdentity.participant()).thenReturn(participant);
        IssuerMetadata metadata = mock(IssuerMetadata.class);
        IssuerMetadata.CredentialObject credObj = mock(IssuerMetadata.CredentialObject.class);
        when(credObj.getId()).thenReturn("cred1");
        when(metadata.getCredentialsSupported()).thenReturn(List.of(credObj));
        when(credentialMetadataService.buildIssuerMetadata()).thenReturn(metadata);
        CredentialRequestMessage msg = CredentialRequestMessage.Builder.newInstance()
            .holderPid("holder1")
            .credentials(List.of(
                CredentialRequestMessage.CredentialReference.Builder.newInstance().id("cred1").build()
            ))
            .build();
        CredentialRequest req = mock(CredentialRequest.class);
        when(req.getIssuerPid()).thenReturn("req-123");
        when(requestRepository.saveForParticipant(eq("participant-a"), any())).thenReturn(req);

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("did:web:holder.example.com")
                .claim("token", "holder-access-token")
                .build();
        CredentialRequest result = issuerService.createCredentialRequest(msg, claims);

        assertSame(req, result);
        ArgumentCaptor<CredentialRequest> requestCaptor = ArgumentCaptor.forClass(CredentialRequest.class);
        verify(requestRepository).saveForParticipant(eq("participant-a"), requestCaptor.capture());
        assertEquals("participant-a", requestCaptor.getValue().getParticipantContextId());
        assertEquals("did:web:holder.example.com", requestCaptor.getValue().getHolderDid());
        assertEquals("holder-access-token", requestCaptor.getValue().getClientAccessToken());
        ArgumentCaptor<DcpAuditEventType> typeCaptor = ArgumentCaptor.forClass(DcpAuditEventType.class);
        verify(auditPublisher).publishEvent(typeCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertEquals(DcpAuditEventType.CREDENTIAL_REQUEST_RECEIVED, typeCaptor.getValue());
    }

    @Test
    void createCredentialRequest_nonStringClientToken_throwsSecurityException() {
        IssuerMetadata metadata = mock(IssuerMetadata.class);
        IssuerMetadata.CredentialObject credObj = mock(IssuerMetadata.CredentialObject.class);
        when(credObj.getId()).thenReturn("cred1");
        when(metadata.getCredentialsSupported()).thenReturn(List.of(credObj));
        when(credentialMetadataService.buildIssuerMetadata()).thenReturn(metadata);
        CredentialRequestMessage msg = CredentialRequestMessage.Builder.newInstance()
                .holderPid("holder1")
                .credentials(List.of(
                        CredentialRequestMessage.CredentialReference.Builder.newInstance().id("cred1").build()
                ))
                .build();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("did:web:holder.example.com")
                .claim("token", 123)
                .build();

        assertThrows(SecurityException.class, () -> issuerService.createCredentialRequest(msg, claims));
    }

    @Test
    void createCredentialRequest_unsupportedCredential_throws() {
        IssuerMetadata metadata = mock(IssuerMetadata.class);
        IssuerMetadata.CredentialObject credObj = mock(IssuerMetadata.CredentialObject.class);
        when(credObj.getId()).thenReturn("cred1");
        when(metadata.getCredentialsSupported()).thenReturn(List.of(credObj));
        when(credentialMetadataService.buildIssuerMetadata()).thenReturn(metadata);
        CredentialRequestMessage msg = CredentialRequestMessage.Builder.newInstance()
            .holderPid("holder1")
            .credentials(List.of(
                CredentialRequestMessage.CredentialReference.Builder.newInstance().id("bad").build()
            ))
            .build();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> issuerService.createCredentialRequest(msg, jwtClaimsSet));
        assertTrue(ex.getMessage().contains("Credential 'bad' is not supported by this issuer."));
    }

    @Test
    void createCredentialRequest_metadataNotAvailable_throws() {
        CredentialRequestMessage msg = mock(CredentialRequestMessage.class);
        when(credentialMetadataService.buildIssuerMetadata()).thenThrow(new IllegalStateException("no meta"));
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> issuerService.createCredentialRequest(msg, jwtClaimsSet));
        assertTrue(ex.getMessage().contains("Issuer metadata not configured"));
    }

    // --- getRequestByIssuerPid ---
    @Test
    void getRequestByIssuerPid_owner_returnsRequest() {
        stubIssuerParticipant();
        CredentialRequest req = mock(CredentialRequest.class);
        when(req.getHolderDid()).thenReturn("did:example:holder");
        when(requestRepository.findByParticipantContextIdAndIssuerPid("participant-a", "id1")).thenReturn(Optional.of(req));
        Optional<CredentialRequest> result = issuerService.getRequestByIssuerPid("id1", "did:example:holder");
        assertTrue(result.isPresent());
        assertSame(req, result.get());
    }

    @Test
    void getRequestByIssuerPid_otherClient_returnsEmpty() {
        stubIssuerParticipant();
        CredentialRequest req = mock(CredentialRequest.class);
        when(req.getHolderDid()).thenReturn("did:example:holder");
        when(requestRepository.findByParticipantContextIdAndIssuerPid("participant-a", "id1")).thenReturn(Optional.of(req));
        assertTrue(issuerService.getRequestByIssuerPid("id1", "did:example:other").isEmpty());
    }

    @Test
    void getRequestByIssuerPid_noStoredOwner_returnsEmpty() {
        stubIssuerParticipant();
        CredentialRequest req = mock(CredentialRequest.class);
        when(req.getHolderDid()).thenReturn(null);
        when(requestRepository.findByParticipantContextIdAndIssuerPid("participant-a", "id1")).thenReturn(Optional.of(req));
        assertTrue(issuerService.getRequestByIssuerPid("id1", "did:example:holder").isEmpty());
    }

    @Test
    void getRequestByIssuerPid_unknownRequest_returnsEmpty() {
        stubIssuerParticipant();
        when(requestRepository.findByParticipantContextIdAndIssuerPid("participant-a", "id1")).thenReturn(Optional.empty());
        assertTrue(issuerService.getRequestByIssuerPid("id1", "did:example:holder").isEmpty());
    }

    @Test
    void getRequestByIssuerPid_nullOrBlankArguments_returnsEmpty() {
        assertTrue(issuerService.getRequestByIssuerPid(null, "did:example:holder").isEmpty());
        assertTrue(issuerService.getRequestByIssuerPid("", "did:example:holder").isEmpty());
        assertTrue(issuerService.getRequestByIssuerPid("id1", null).isEmpty());
        assertTrue(issuerService.getRequestByIssuerPid("id1", " ").isEmpty());
        verifyNoInteractions(requestRepository);
    }

    // --- getMetadata ---
    @Test
    void getMetadata_success() {
        IssuerMetadata metadata = mock(IssuerMetadata.class);
        when(credentialMetadataService.buildIssuerMetadata()).thenReturn(metadata);
        assertSame(metadata, issuerService.getMetadata());
    }

    private void stubIssuerParticipant() {
        ParticipantContext participant = mock(ParticipantContext.class);
        when(participant.id()).thenReturn("participant-a");
        when(issuerIdentity.participant()).thenReturn(participant);
    }
}
