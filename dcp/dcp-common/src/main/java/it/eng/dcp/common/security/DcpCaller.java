package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.ParticipantContext;
import jakarta.validation.ValidationException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A caller whose Self-Issued ID Token was verified against a participant context.
 *
 * @param callerDid         the validated {@code sub} DID of the Self-Issued ID Token
 * @param participantContext the participant the token was addressed to ({@code aud}) and the request was routed to
 * @param accessTokenClaims the claims of the access token carried in the {@code token} claim; empty when the
 *                          protocol endpoint requires none
 * @param scopes            the scopes granted by the access token
 */
public record DcpCaller(
        String callerDid,
        ParticipantContext participantContext,
        Map<String, Object> accessTokenClaims,
        List<String> scopes) {

    /**
     * Validates the caller and copies its collections.
     *
     * @throws ValidationException if the caller DID or the participant context is missing
     */
    public DcpCaller {
        if (callerDid == null || callerDid.isBlank()) {
            throw new ValidationException("DcpCaller - callerDid must not be blank");
        }
        if (participantContext == null) {
            throw new ValidationException("DcpCaller - participantContext must not be null");
        }
        accessTokenClaims = accessTokenClaims == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(accessTokenClaims));
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
    }
}
