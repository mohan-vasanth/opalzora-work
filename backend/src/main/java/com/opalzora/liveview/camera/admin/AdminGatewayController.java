package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.camera.admin.AdminCameraDtos.Gateway;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Site gateways. ADMIN only (see SecurityConfig); writes need CSRF. Gateways are recorded, never deleted. */
@RestController
@Validated
@RequestMapping("/api/admin/camera-gateways")
public class AdminGatewayController {

    private final SiteGatewayAdminService service;

    public AdminGatewayController(SiteGatewayAdminService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Gateway>> list(@RequestParam(required = false) UUID siteId) {
        return ApiResponse.ok(service.listGateways(siteId));
    }

    @GetMapping("/{id}")
    public ApiResponse<Gateway> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.getGateway(id));
    }

    @PutMapping("/{id}")
    public ApiResponse<Gateway> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                       @Valid @RequestBody AdminCameraDtos.GatewayRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.updateGateway(id, body, admin, req.getRemoteAddr()));
    }

    @PostMapping("/{id}/revoke")
    public ApiResponse<Gateway> revoke(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id, HttpServletRequest req) {
        return ApiResponse.ok(service.revokeGateway(id, admin, req.getRemoteAddr()));
    }
}
