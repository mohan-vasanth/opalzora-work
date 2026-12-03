package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.camera.StreamKind;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.AdminCamera;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Page;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Settings;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SourceResult;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.TestResult;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin camera management. Every route is under /api/admin/**, which SecurityConfig restricts to ROLE_ADMIN (read from
 * the database per request); writes also need the CSRF token. No response contains a stream address or ciphertext.
 */
@RestController
@Validated
public class AdminCameraController {

    private final CameraAdminService service;

    public AdminCameraController(CameraAdminService service) {
        this.service = service;
    }

    @GetMapping("/api/admin/camera-settings")
    public ApiResponse<Settings> settings() {
        return ApiResponse.ok(service.settings());
    }

    @GetMapping("/api/admin/cameras")
    public ApiResponse<Page> list(@RequestParam(required = false) UUID projectId,
                                  @RequestParam(required = false) UUID siteId,
                                  @RequestParam(required = false) Boolean active,
                                  @RequestParam(required = false) @Size(max = 100) String q,
                                  @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
                                  @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(service.list(projectId, siteId, active, q, page, size));
    }

    @GetMapping("/api/admin/cameras/{id}")
    public ApiResponse<AdminCamera> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping("/api/admin/projects/{projectId}/cameras")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AdminCamera> create(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID projectId,
                                           @Valid @RequestBody AdminCameraDtos.CameraRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.create(projectId, body, admin, req.getRemoteAddr()));
    }

    @PutMapping("/api/admin/cameras/{id}")
    public ApiResponse<AdminCamera> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                           @Valid @RequestBody AdminCameraDtos.CameraRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.update(id, body, admin, req.getRemoteAddr()));
    }

    @PatchMapping("/api/admin/cameras/{id}/status")
    public ApiResponse<AdminCamera> status(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                           @Valid @RequestBody AdminCameraDtos.StatusRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.setStatus(id, body.active(), admin, req.getRemoteAddr()));
    }

    @PutMapping("/api/admin/cameras/{id}/project")
    public ApiResponse<AdminCamera> move(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                         @Valid @RequestBody AdminCameraDtos.ProjectMoveRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.moveToProject(id, body.projectId(), admin, req.getRemoteAddr()));
    }

    /** Write-only: the stream address goes in and only {kind, configured, keyVersion, updatedAt} comes back. */
    @PutMapping("/api/admin/cameras/{id}/credentials/{kind}")
    public ApiResponse<SourceResult> setCredentials(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                                    @PathVariable StreamKind kind, @Valid @RequestBody AdminCameraDtos.SourceRequest body,
                                                    HttpServletRequest req) {
        return ApiResponse.ok(service.setSource(id, kind, body.rtspUrl(), admin, req.getRemoteAddr()));
    }

    @DeleteMapping("/api/admin/cameras/{id}/credentials/{kind}")
    public ApiResponse<SourceResult> removeCredentials(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                                       @PathVariable StreamKind kind, HttpServletRequest req) {
        return ApiResponse.ok(service.removeSource(id, kind, admin, req.getRemoteAddr()));
    }

    @PostMapping("/api/admin/cameras/{id}/test")
    public ApiResponse<TestResult> test(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id, HttpServletRequest req) {
        return ApiResponse.ok(service.test(id, admin, req.getRemoteAddr()));
    }
}
