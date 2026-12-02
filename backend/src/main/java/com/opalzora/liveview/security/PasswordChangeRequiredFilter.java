package com.opalzora.liveview.security;

import com.opalzora.liveview.common.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * First-login rule, enforced on the server: while a temporary password is in use, the account can only
 * see who it is, change the password, refresh or sign out. Everything else returns 403 PASSWORD_CHANGE_REQUIRED.
 * (Not a Spring bean on purpose, so it runs only inside the security filter chain.)
 */
public class PasswordChangeRequiredFilter extends OncePerRequestFilter {

    private static final Set<String> ALLOWED = Set.of(
            "/api/auth/me", "/api/auth/password", "/api/auth/logout", "/api/auth/refresh", "/api/auth/csrf");

    private final SecurityErrorWriter errors;

    public PasswordChangeRequiredFilter(SecurityErrorWriter errors) {
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (auth != null && auth.getPrincipal() instanceof LiveViewPrincipal p && p.mustChangePassword()
                && path.startsWith("/api/") && !ALLOWED.contains(path)) {
            errors.write(req, res, ErrorCode.PASSWORD_CHANGE_REQUIRED);
            return;
        }
        chain.doFilter(req, res);
    }
}
