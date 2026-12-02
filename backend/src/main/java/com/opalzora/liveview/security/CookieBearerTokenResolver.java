package com.opalzora.liveview.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;

/**
 * Reads the access token from the HttpOnly cookie only (Authorization headers are ignored, so the
 * CSRF protection that guards cookie-authenticated requests cannot be bypassed).
 * Sign-in, refresh, sign-out and the CSRF/health endpoints ignore the cookie, so a stale or expired
 * token can never block a user from signing in again.
 */
public class CookieBearerTokenResolver implements BearerTokenResolver {

    private static final Set<String> IGNORE = Set.of(
            "/api/auth/login", "/api/auth/refresh", "/api/auth/logout", "/api/auth/csrf");

    @Override
    public String resolve(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (IGNORE.contains(path) || !path.startsWith("/api/")) return null;
        return AuthCookies.read(request, AuthCookies.ACCESS).orElse(null);
    }
}
