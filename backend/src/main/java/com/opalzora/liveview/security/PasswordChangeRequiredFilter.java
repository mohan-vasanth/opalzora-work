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
 * First-login rule, enforced on the server. A temporary credential permits the account to complete its required
 * setup or password change and to use common session endpoints. Other API calls return 403.
 * (Not a Spring bean on purpose, so it runs only inside the security filter chain.)
 */
public class PasswordChangeRequiredFilter extends OncePerRequestFilter {

    private static final Set<String> SESSION_ENDPOINTS = Set.of(
            "/api/auth/me", "/api/auth/logout", "/api/auth/refresh", "/api/auth/csrf");

    private final SecurityErrorWriter errors;

    public PasswordChangeRequiredFilter(SecurityErrorWriter errors) {
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (auth != null && auth.getPrincipal() instanceof LiveViewPrincipal p
                && (p.mustChangePassword() || p.mustCompleteAccountSetup())
                && path.startsWith("/api/") && !allowedWhilePending(p, path)) {
            errors.write(req, res, ErrorCode.PASSWORD_CHANGE_REQUIRED);
            return;
        }
        chain.doFilter(req, res);
    }

    private static boolean allowedWhilePending(LiveViewPrincipal principal, String path) {
        String requiredAction = principal.mustCompleteAccountSetup() ? "/api/auth/account-setup" : "/api/auth/password";
        return SESSION_ENDPOINTS.contains(path) || requiredAction.equals(path);
    }
}
