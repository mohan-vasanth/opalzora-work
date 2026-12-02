package com.opalzora.liveview.security;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Authentication whose authorities come from liveview.profiles.role (ROLE_ADMIN / ROLE_CUSTOMER). */
public class LiveViewAuthentication extends AbstractAuthenticationToken {

    private final LiveViewPrincipal principal;

    public LiveViewAuthentication(LiveViewPrincipal principal) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name())));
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
