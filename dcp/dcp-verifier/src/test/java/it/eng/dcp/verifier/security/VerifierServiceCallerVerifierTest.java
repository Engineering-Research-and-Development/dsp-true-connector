package it.eng.dcp.verifier.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import it.eng.dcp.common.client.SimpleOkHttpRestClient;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import it.eng.dcp.common.security.DcpCaller;
import it.eng.dcp.common.service.IssuerTrustService;
import it.eng.dcp.common.service.audit.DcpAuditEventPublisher;
import it.eng.dcp.common.service.did.HttpDidResolverService;
import it.eng.dcp.common.service.sts.SelfIssuedIdTokenService;
import it.eng.dcp.verifier.service.VerifierService;
import it.eng.dcp.verifier.service.VerifierService.PresentationFlowResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.text.ParseException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VerifierServiceCallerVerifierTest {

    private static final String VERIFIER_DID = "did:web:localhost:8080:verifier";
    private static final String PRESENTER_DID = "did:web:localhost:8080:presenter";
    private static final String VICTIM_DID = "did:web:localhost:8080:victim";

    private final ParticipantContext participant = new ParticipantContext(ParticipantContext.DEFAULT_ID, VERIFIER_DID,
            new SigningKeyReference("eckey.p12", "alias"), List.of(), Map.of(), null, ParticipantState.ENABLED);

    @Test
    @DisplayName("The caller is the flow's validated DID with the access token claims and scopes")
    void verify_validFlow_returnsCaller() throws Exception {
        VerifierService verifierService = mock(VerifierService.class);
        ECKey key = new ECKeyGenerator(Curve.P_256).keyID("k").generate();
        String accessToken = sign(new JWTClaimsSet.Builder().issuer(PRESENTER_DID).subject(PRESENTER_DID)
                .claim("scope", List.of("MembershipCredential")).build(), key);
        when(verifierService.validateAndQueryHolderPresentations("si-token", participant))
                .thenReturn(new PresentationFlowResult(accessToken, PRESENTER_DID, "http://holder/dcp",
                        List.of("MembershipCredential"), null, List.of()));

        DcpCaller caller = new VerifierServiceCallerVerifier(verifierService).verify("si-token", participant);

        assertEquals(PRESENTER_DID, caller.callerDid());
        assertSame(participant, caller.participantContext());
        assertEquals(List.of("MembershipCredential"), caller.scopes());
        assertEquals(PRESENTER_DID, caller.accessTokenClaims().get("iss"));
    }

    @Test
    @DisplayName("A verification failure of the flow is propagated")
    void verify_flowRejects_propagates() throws Exception {
        VerifierService verifierService = mock(VerifierService.class);
        when(verifierService.validateAndQueryHolderPresentations("bad", participant))
                .thenThrow(new SecurityException("invalid"));

        assertThrows(SecurityException.class,
                () -> new VerifierServiceCallerVerifier(verifierService).verify("bad", participant));
    }

    @Test
    @DisplayName("A valid token wrapping a foreign access token authenticates neither party")
    void verify_wrappedForeignAccessToken_rejected() throws Exception {
        SelfIssuedIdTokenService tokenService = mock(SelfIssuedIdTokenService.class);
        HttpDidResolverService didResolver = mock(HttpDidResolverService.class);
        SimpleOkHttpRestClient httpClient = mock(SimpleOkHttpRestClient.class);
        VerifierService realVerifier = new VerifierService(tokenService, didResolver, httpClient, new ObjectMapper(),
                mock(IssuerTrustService.class), mock(DcpAuditEventPublisher.class));
        ECKey presenterKey = new ECKeyGenerator(Curve.P_256).keyID("presenter-key").generate();
        ECKey victimKey = new ECKeyGenerator(Curve.P_256).keyID("victim-key").generate();
        String victimAccessToken = sign(new JWTClaimsSet.Builder().issuer(VICTIM_DID).subject(VICTIM_DID)
                .audience(VERIFIER_DID).claim("scope", List.of("MembershipCredential")).build(), victimKey);
        String wrappingToken = sign(new JWTClaimsSet.Builder().issuer(PRESENTER_DID).subject(PRESENTER_DID)
                .audience(VERIFIER_DID).issueTime(new Date())
                .expirationTime(new Date(System.currentTimeMillis() + 300000)).jwtID(UUID.randomUUID().toString())
                .claim("token", victimAccessToken).build(), presenterKey);
        when(tokenService.validateToken(wrappingToken, participant))
                .thenReturn(SignedJWT.parse(wrappingToken).getJWTClaimsSet());

        assertThrows(SecurityException.class,
                () -> new VerifierServiceCallerVerifier(realVerifier).verify(wrappingToken, participant));
        verifyNoInteractions(didResolver, httpClient);
    }

    @Test
    @DisplayName("A network failure of the flow is propagated")
    void verify_networkFailure_propagates() throws Exception {
        VerifierService verifierService = mock(VerifierService.class);
        when(verifierService.validateAndQueryHolderPresentations(any(), any())).thenThrow(new IOException("down"));

        assertThrows(IOException.class,
                () -> new VerifierServiceCallerVerifier(verifierService).verify("t", participant));
    }

    private static String sign(JWTClaimsSet claims, ECKey key) throws JOSEException, ParseException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }
}
