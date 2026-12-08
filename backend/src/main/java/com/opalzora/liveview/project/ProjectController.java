package com.opalzora.liveview.project;

import com.opalzora.liveview.camera.stream.CameraStatusService;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.project.ProjectDtos.HomeSummary;
import com.opalzora.liveview.project.ProjectDtos.Project;
import com.opalzora.liveview.project.ProjectDtos.ProjectListItem;
import com.opalzora.liveview.project.ProjectDtos.Stage;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.settings.SettingsService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only project endpoints used by the customer portal. Customers see only their own projects;
 * admins see all. Photos, reports, inspections and cameras arrive in Phases 4–6 behind the same gate.
 */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectRepository projects;
    private final ProjectAccessService access;
    private final SettingsService settings;
    private final CameraStatusService cameraStatus;

    public ProjectController(ProjectRepository projects, ProjectAccessService access, SettingsService settings, CameraStatusService cameraStatus) {
        this.projects = projects;
        this.access = access;
        this.settings = settings;
        this.cameraStatus = cameraStatus;
    }

    @GetMapping
    public ApiResponse<List<ProjectListItem>> list(@AuthenticationPrincipal LiveViewPrincipal user) {
        return ApiResponse.ok(user.isAdmin() ? projects.listAll() : projects.listForCustomer(user.id()));
    }

    @GetMapping("/{projectId}")
    public ApiResponse<Project> get(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        return ApiResponse.ok(access.requireReadable(user, projectId, req.getRemoteAddr()));
    }

    @GetMapping("/{projectId}/stages")
    public ApiResponse<List<Stage>> stages(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        access.requireReadable(user, projectId, req.getRemoteAddr());
        return ApiResponse.ok(projects.stages(projectId));
    }

    @GetMapping("/{projectId}/summary")
    public ApiResponse<HomeSummary> summary(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        Project p = access.requireReadable(user, projectId, req.getRemoteAddr());
        return ApiResponse.ok(new HomeSummary(
                p,
                projects.stages(projectId),
                settings.contact(),
                projects.activeCameraCount(projectId),
                cameraStatus.firstStatus(p), // null while streaming is off or the project has no enabled camera
                projects.latestPhotoDay(projectId).orElse(null),
                projects.latestReport(projectId).orElse(null),
                projects.latestInspection(projectId).orElse(null),
                null));
    }
}
