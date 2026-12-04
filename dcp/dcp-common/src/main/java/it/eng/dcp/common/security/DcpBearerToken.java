package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.ParticipantContext;
import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.util.Collections;
import java.util.Objects;

/**
 * Unauthenticated authentication request holding a Self-Issued ID Token and the participant the request is
 * routed to. {@link DcpAuthenticationProvider} turns it into a {@link DcpCallerAuthentication}.
 */
public class DcpBearerToken extends AbstractAuthenticationToken {

    private final transient String token;
    private final transient ParticipantContext participant;

    /**
     * Creates an unauthenticated token.
     *
     * @param token       the raw Self-Issued ID Token from the {@code Authorization} header
     * @param participant the participant the request is routed to
     */
    public DcpBearerToken(String token, ParticipantContext participant) {
        super(Collections.emptyList());
        this.token = Objects.requireNonNull(token, "token");
        this.participant = Objects.requireNonNull(participant, "participant");
        setAuthenticated(false);
    }

    /**
     * Gets the raw token.
     *
     * @return the Self-Issued ID Token
     */
    public String getToken() {
        return token;
    }

    /**
     * Gets the participant the request is routed to.
     *
     * @return the participant context
     */
    public ParticipantContext getParticipant() {
        return participant;
    }

    @Override
    public Object getCredentials() {
        return token;
    }

    @Override
    public Object getPrincipal() {
        return participant.did();
    }
}
