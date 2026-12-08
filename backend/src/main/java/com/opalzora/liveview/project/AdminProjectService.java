package com.opalzora.liveview.project;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.stream.StreamRevocationService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.project.AdminProjectDtos.AdminProject;
import com.opalzora.liveview.project.AdminProjectDtos.Page;
import com.opalzora.liveview.project.AdminProjectDtos.ProjectRequest;
import com.opalzora.liveview.project.AdminProjectDtos.StageRequest;
import com.opalzora.liveview.project.AdminProjectRepository.ProjectDefaults;
import com.opalzora.liveview.project.AdminProjectRepository.StageRow;
import com.opalzora.liveview.project.ProjectDtos.Stage;
import com.opalzora.liveview.security.LiveViewPrincipal;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminProjectService {

    private final AdminProjectRepository projects;
    private final ProjectRepository reads;
    private final AuditService audit;
    private final Clock clock;
    private final StreamRevocationService streams;

    public AdminProjectService(AdminProjectRepository projects, ProjectRepository reads, AuditService audit, Clock clock,
                               StreamRevocationService streams) {
        this.projects = projects;
        this.reads = reads;
        this.audit = audit;
        this.clock = clock;
        this.streams = streams;
    }

    public Page list(String q, UUID customerId, String status, int page, int size) {
        String query = q == null || q.isBlank() ? null : q.strip();
        return new Page(projects.list(query, customerId, status, size, page * size), projects.count(query, customerId, status), page, size);
    }

    public AdminProject get(UUID id) {
        return projects.find(id).orElseThrow(ApiException::notFound);
    }

    /** Creates the project, its 5 default stages and its 6 inspection records in one transaction. */
    @Transactional
    public AdminProject create(ProjectRequest r, LiveViewPrincipal admin, String ip) {
        ProjectDefaults d = validate(r);
        requireActiveCustomer(r.customerId());
        UUID id = projects.insert(r, d, admin.id());
        projects.insertDefaultStages(id);
        projects.insertDefaultInspections(id, admin.id());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.PROJECT_CREATED, "project", id.toString(), id,
                Map.of("customerId", r.customerId().toString()), ip));
        return get(id);
    }

    @Transactional
    public AdminProject update(UUID id, ProjectRequest r, LiveViewPrincipal admin, String ip) {
        UUID currentCustomer = projects.customerOf(id).orElseThrow(ApiException::notFound);
        ProjectDefaults d = validate(r);
        boolean reassigned = !currentCustomer.equals(r.customerId());
        if (reassigned) requireActiveCustomer(r.customerId()); // an unchanged owner may be inactive; a new owner must be active
        projects.update(id, r, d);
        if (reassigned) streams.revokeProject(id, "PROJECT_REASSIGNED"); // the previous owner's live views end now
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.PROJECT_UPDATED, "project", id.toString(), id,
                reassigned ? Map.of("reassignedTo", r.customerId().toString()) : Map.of(), ip));
        return get(id);
    }

    public AdminProject setStatus(UUID id, String status, LiveViewPrincipal admin, String ip) {
        AdminProject before = get(id);
        projects.setStatus(id, status);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.PROJECT_STATUS_CHANGED, "project", id.toString(), id,
                Map.of("from", before.status(), "to", status), ip));
        return get(id);
    }

    public List<Stage> stages(UUID projectId) {
        get(projectId);
        return reads.stages(projectId);
    }

    @Transactional
    public List<Stage> updateStage(UUID projectId, UUID stageId, StageRequest r, LiveViewPrincipal admin, String ip) {
        AdminProject project = get(projectId);
        if (r.name() == null && r.status() == null) throw ApiException.validation("status", "Send a name or a status to change.");
        StageRow stage = projects.findStage(projectId, stageId).orElseThrow(ApiException::notFound); // a stage of another project is "not found"
        if ("IN_PROGRESS".equals(r.status()) && projects.otherStageInProgress(projectId, stageId)) {
            throw ApiException.conflict("status", "Another stage is already in progress. Complete it first.");
        }
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(project.viewingHours().timezone())));
        projects.updateStage(stageId, r.name() == null ? null : r.name().strip(), r.status(), today);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.STAGE_UPDATED, "stage", stageId.toString(), projectId,
                Map.of("from", stage.status(), "to", r.status() == null ? stage.status() : r.status()), ip));
        return reads.stages(projectId);
    }

    // ------------------------------------------------------------------ rules

    private ProjectDefaults validate(ProjectRequest r) {
        Map<String, String> errors = new LinkedHashMap<>();
        String vs = r.viewingStart() == null ? "09:00" : r.viewingStart();
        String ve = r.viewingEnd() == null ? "17:00" : r.viewingEnd();
        String tz = r.timezone() == null || r.timezone().isBlank() ? "Asia/Kolkata" : r.timezone().strip();
        if (r.startDate() != null && r.expectedCompletionDate() != null && r.expectedCompletionDate().isBefore(r.startDate())) {
            errors.put("expectedCompletionDate", "The expected completion cannot be before the start date.");
        }
        if (!LocalTime.parse(ve).isAfter(LocalTime.parse(vs))) errors.put("viewingEnd", "The viewing end must be after the start.");
        try {
            ZoneId.of(tz);
        } catch (DateTimeException e) {
            errors.put("timezone", "Use a time zone such as Asia/Kolkata.");
        }
        if (!errors.isEmpty()) throw ApiException.validation(errors);
        return new ProjectDefaults(r.status() == null ? "ACTIVE" : r.status(), r.progressPercentage() == null ? 0 : r.progressPercentage(), vs, ve, tz);
    }

    private void requireActiveCustomer(UUID customerId) {
        if (!projects.isActiveCustomer(customerId)) throw ApiException.validation("customerId", "Choose an active customer.");
    }
}
