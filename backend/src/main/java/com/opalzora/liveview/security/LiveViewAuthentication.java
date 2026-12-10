package com.opalzora.liveview.security;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Authentication for a profile. Setup sessions have no application role. */
public class LiveViewAuthentication extends AbstractAuthenticationToken {

    private final LiveViewPrincipal principal;

    public LiveViewAuthentication(LiveViewPrincipal principal) {
        super(principal.mustCompleteAccountSetup() ? List.of()
                : List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name())));
        this.principal = principal;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return ""; // the token itself is never kept on the authentication object
    }

    @Override
    public LiveViewPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public String getName() {
        return principal.id().toString();
    }
}
