package com.opalzora.liveview.camera.gateway;

import com.opalzora.liveview.camera.media.IpAllowList;
import com.opalzora.liveview.camera.media.MediaProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates the site gateway's machine requests under {@code /api/gateway/**} from {@code Authorization: Bearer
 * lvgw_…}. It only ever acts on that path family and only grants the {@code GATEWAY} role, so a gateway token can
 * never be used on a customer or admin endpoint, and cookies play no part. A request from outside the optional network
 * allow-list, or with no valid token, simply stays unauthenticated and the normal rules answer 401.
 * (Not a Spring bean on purpose, so it runs only inside the security filter chain.)
 */
public class GatewayAuthFilter extends OncePerRequestFilter {

    private final GatewayAgentService service;
    private final IpAllowList networks;

    public GatewayAuthFilter(GatewayAgentService service, MediaProperties media) {
        this.service = service;
        this.networks = new IpAllowList(media.gatewayAllowedCidrsOrEmpty());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        return !path.startsWith("/api/gateway/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String header = req.getHeader(HttpHeaders.AUTHORIZATION);
        boolean networkOk = networks.isEmpty() || networks.matches(req.getRemoteAddr());
        if (networkOk && header != null && header.startsWith("Bearer ")) {
            Optional<GatewayPrincipal> gw = service.authenticate(header.substring("Bearer ".length()).strip());
            if (gw.isPresent()) {
                SecurityContext ctx = SecurityContextHolder.createEmptyContext();
                ctx.setAuthentication(new UsernamePasswordAuthenticationToken(gw.get(), null, List.of(new SimpleGrantedAuthority("ROLE_GATEWAY"))));
                SecurityContextHolder.setContext(ctx);
            }
        }
        chain.doFilter(req, res);
    }
}
