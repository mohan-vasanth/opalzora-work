package com.opalzora.liveview.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests from the HttpOnly access-token cookie, including restricted setup sessions.
 *
 * Why not Spring's oauth2ResourceServer()? It exempts every request its token resolver recognises from
 * CSRF protection — correct for Authorization headers (browsers never attach them automatically) but
 * wrong for cookies (browsers always do). Using it with a cookie resolver silently disabled CSRF on all
 * signed-in requests. This filter verifies tokens identically (same JwtDecoder: signature, issuer,
 * audience, expiry; same profile checks) while leaving CSRF protection fully in force.
 */
public class CookieJwtAuthenticationFilter extends OncePerRequestFilter {

    private final CookieBearerTokenResolver resolver = new CookieBearerTokenResolver();
    private final AccountSetupSessions setupSessions;
    private final AuthenticationManager manager;
    private final AuthenticationEntryPoint entryPoint;

    public CookieJwtAuthenticationFilter(JwtDecoder decoder, ProfileJwtConverter converter,
                                         AccountSetupSessions setupSessions, AuthenticationEntryPoint entryPoint) {
        JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
        provider.setJwtAuthenticationConverter(converter);
        this.manager = new ProviderManager(provider);
        this.setupSessions = setupSessions;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String token = resolver.resolve(req);
        if (token == null) {
            chain.doFilter(req, res);
            return;
        }
        try {
            Authentication auth = AccountSetupSessions.isSetupToken(token)
                    ? setupSessions.authenticate(token) : manager.authenticate(new BearerTokenAuthenticationToken(token));
            SecurityContext ctx = SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(auth);
            SecurityContextHolder.setContext(ctx);
        } catch (AuthenticationException e) {
            SecurityContextHolder.clearContext();
            entryPoint.commence(req, res, e);
            return;
        }
        chain.doFilter(req, res);
    }
}
