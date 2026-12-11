package it.eng.dcp.common.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Objects;

/**
 * Authenticated DCP caller. The principal is the {@link DcpCaller}; the token itself is not retained.
 */
public class DcpCallerAuthentication extends AbstractAuthenticationToken {

    /** The authority granted to a verified DCP caller on a protocol endpoint. */
    public static final String ROLE_CONNECTOR = "ROLE_CONNECTOR";

    private final transient DcpCaller caller;

    /**
     * Creates an authenticated token.
     *
     * @param caller the verified caller
     */
    public DcpCallerAuthentication(DcpCaller caller) {
        super(List.of(new SimpleGrantedAuthority(ROLE_CONNECTOR)));
        this.caller = Objects.requireNonNull(caller, "caller");
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public DcpCaller getPrincipal() {
        return caller;
    }

    @Override
    public String getName() {
        return caller.callerDid();
    }
}
