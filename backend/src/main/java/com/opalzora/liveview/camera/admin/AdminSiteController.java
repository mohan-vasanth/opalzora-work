package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.camera.admin.AdminCameraDtos.Gateway;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Site;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Camera sites, plus registering a gateway under a site. ADMIN only (see SecurityConfig); writes need CSRF. */
@RestController
@Validated
@RequestMapping("/api/admin/camera-sites")
public class AdminSiteController {

    private final SiteGatewayAdminService service;

    public AdminSiteController(SiteGatewayAdminService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Site>> list() {
        return ApiResponse.ok(service.listSites());
    }

    @GetMapping("/{id}")
    public ApiResponse<Site> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.getSite(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Site> create(@AuthenticationPrincipal LiveViewPrincipal admin, @Valid @RequestBody AdminCameraDtos.SiteRequest body,
                                    HttpServletRequest req) {
        return ApiResponse.ok(service.createSite(body, admin, req.getRemoteAddr()));
    }

    @PutMapping("/{id}")
    public ApiResponse<Site> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                    @Valid @RequestBody AdminCameraDtos.SiteRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.updateSite(id, body, admin, req.getRemoteAddr()));
    }

    @PostMapping("/{siteId}/gateways")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Gateway> registerGateway(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID siteId,
                                                @Valid @RequestBody AdminCameraDtos.GatewayRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.registerGateway(siteId, body, admin, req.getRemoteAddr()));
    }
}
