package it.eng.dcp.verifier.security;

import com.nimbusds.jwt.SignedJWT;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.security.DcpCaller;
import it.eng.dcp.common.security.DcpCallerVerifier;
import it.eng.dcp.verifier.service.VerifierService;
import it.eng.dcp.verifier.service.VerifierService.PresentationFlowResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.text.ParseException;
import java.util.Map;

/**
 * {@link DcpCallerVerifier} backed by the {@link VerifierService} presentation flow: it validates the
 * Self-Issued ID Token (signature, {@code iss == sub}, {@code aud} equal to the participant's DID), queries the
 * caller's Credential Service and validates the returned presentations.
 */
@Slf4j
@Component
public class VerifierServiceCallerVerifier implements DcpCallerVerifier {

    private final VerifierService verifierService;

    /**
     * Creates the adapter.
     *
     * @param verifierService the Verifier service running the presentation flow
     */
    public VerifierServiceCallerVerifier(VerifierService verifierService) {
        this.verifierService = verifierService;
    }

    @Override
    public DcpCaller verify(String selfIssuedIdToken, ParticipantContext participant) throws IOException {
        PresentationFlowResult result = verifierService.validateAndQueryHolderPresentations(selfIssuedIdToken, participant);
        log.debug("DCP caller {} verified with {} presentation(s) and scopes {}", result.getHolderDid(),
                result.getValidatedPresentations().size(), result.getScopes());
        // The principal is the validated Self-Issued ID Token sub, never a DID read from the access token
        return new DcpCaller(result.getHolderDid(), participant, accessTokenClaims(result.getAccessToken()),
                result.getScopes());
    }

    private Map<String, Object> accessTokenClaims(String accessToken) {
        try {
            return SignedJWT.parse(accessToken).getJWTClaimsSet().getClaims();
        } catch (ParseException e) {
            // The flow already parsed this token, so this is not reachable for a verified caller
            throw new SecurityException("Access token claims cannot be read", e);
        }
    }
}
