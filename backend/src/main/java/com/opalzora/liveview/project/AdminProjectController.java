package com.opalzora.liveview.project;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.project.AdminProjectDtos.AdminProject;
import com.opalzora.liveview.project.AdminProjectDtos.Page;
import com.opalzora.liveview.project.ProjectDtos.Stage;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Project management. /api/admin/** requires ROLE_ADMIN (from the database); every write needs CSRF. */
@RestController
@Validated
@RequestMapping("/api/admin/projects")
public class AdminProjectController {

    private final AdminProjectService service;

    public AdminProjectController(AdminProjectService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Page> list(@RequestParam(required = false) @Size(max = 100) String q,
                                  @RequestParam(required = false) UUID customerId,
                                  @RequestParam(required = false) @Pattern(regexp = AdminProjectDtos.STATUS_PATTERN) String status,
                                  @RequestParam(defaultValue = "0") @Min(0) @Max(100000) int page,
                                  @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(service.list(q, customerId, status, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<AdminProject> get(@PathVariable UUID id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AdminProject> create(@AuthenticationPrincipal LiveViewPrincipal admin,
                                            @Valid @RequestBody AdminProjectDtos.ProjectRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.create(body, admin, req.getRemoteAddr()));
    }

    @PutMapping("/{id}")
    public ApiResponse<AdminProject> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                            @Valid @RequestBody AdminProjectDtos.ProjectRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.update(id, body, admin, req.getRemoteAddr()));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<AdminProject> status(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                            @Valid @RequestBody AdminProjectDtos.StatusRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.setStatus(id, body.status(), admin, req.getRemoteAddr()));
    }

    @GetMapping("/{id}/stages")
    public ApiResponse<List<Stage>> stages(@PathVariable UUID id) {
        return ApiResponse.ok(service.stages(id));
    }

    @PatchMapping("/{id}/stages/{stageId}")
    public ApiResponse<List<Stage>> updateStage(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID id,
                                                @PathVariable UUID stageId, @Valid @RequestBody AdminProjectDtos.StageRequest body,
                                                HttpServletRequest req) {
        return ApiResponse.ok(service.updateStage(id, stageId, body, admin, req.getRemoteAddr()));
    }
}
