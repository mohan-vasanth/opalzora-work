package com.opalzora.liveview.camera.gateway;

import com.opalzora.liveview.camera.gateway.GatewayAgentService.Config;
import com.opalzora.liveview.camera.gateway.GatewayAgentService.Heartbeat;
import com.opalzora.liveview.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Machine endpoints for the site gateway ({@code ROLE_GATEWAY}, bearer agent token). The config response carries the
 * decrypted camera addresses of this gateway's cameras and nothing else; it is never cached.
 */
@RestController
@Validated
public class GatewayAgentController {

    private final GatewayAgentService service;

    public GatewayAgentController(GatewayAgentService service) {
        this.service = service;
    }

    @GetMapping("/api/gateway/config")
    public ResponseEntity<ApiResponse<Config>> config(@AuthenticationPrincipal GatewayPrincipal gateway, HttpServletRequest req) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(ApiResponse.ok(service.config(gateway, req.getRemoteAddr())));
    }

    @PostMapping("/api/gateway/heartbeat")
    public ResponseEntity<Void> heartbeat(@AuthenticationPrincipal GatewayPrincipal gateway, @Valid @RequestBody Heartbeat body) {
        service.heartbeat(gateway, body);
        return ResponseEntity.noContent().build();
    }
}
