package com.opalzora.liveview.project;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.project.ProjectDtos.Project;
import com.opalzora.liveview.security.LiveViewPrincipal;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The single gate for project-level authorization. Every endpoint under /api/projects/{id}/… (now and in
 * later phases) must call {@link #requireReadable}. A project the caller may not see is reported as
 * 404 Not Found — identical to a project that does not exist — so ids cannot be probed.
 */
@Service
public class ProjectAccessService {

    private final ProjectRepository projects;
    private final AuditService audit;

    public ProjectAccessService(ProjectRepository projects, AuditService audit) {
        this.projects = projects;
        this.audit = audit;
    }

    public Project requireReadable(LiveViewPrincipal user, UUID projectId, String ip) {
        if (user.isAdmin()) return projects.findAny(projectId).orElseThrow(ApiException::notFound);
        return projects.findForCustomer(projectId, user.id()).orElseThrow(() -> {
            audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.PROJECT_ACCESS_DENIED, "project",
                    projectId.toString(), null, Map.of(), ip));
            return ApiException.notFound();
        });
    }
}
