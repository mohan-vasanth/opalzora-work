package com.opalzora.liveview.report;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.Text;
import com.opalzora.liveview.project.ProjectAccessService;
import com.opalzora.liveview.report.ReportDtos.Manpower;
import com.opalzora.liveview.report.ReportDtos.Material;
import com.opalzora.liveview.report.ReportDtos.Report;
import com.opalzora.liveview.report.ReportDtos.ReportListItem;
import com.opalzora.liveview.report.ReportDtos.ReportRequest;
import com.opalzora.liveview.report.ReportRepository.Row;
import com.opalzora.liveview.security.LiveViewPrincipal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportService {

    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);

    private final ReportRepository reports;
    private final ProjectAccessService access;
    private final AuditService audit;

    public ReportService(ReportRepository reports, ProjectAccessService access, AuditService audit) {
        this.reports = reports;
        this.access = access;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ reads (same gate as every project read)

    public List<ReportListItem> list(LiveViewPrincipal user, UUID projectId, String ip) {
        access.requireReadable(user, projectId, ip);
        return reports.list(projectId);
    }

    public Report get(LiveViewPrincipal user, UUID projectId, LocalDate date, String ip) {
        access.requireReadable(user, projectId, ip);
        return reports.findByDate(projectId, date).orElseThrow(ApiException::notFound);
    }

    // ------------------------------------------------------------------ admin writes

    @Transactional
    public Report create(LiveViewPrincipal admin, UUID projectId, ReportRequest r, String ip) {
        access.requireReadable(admin, projectId, ip); // 404 if the project does not exist
        if (r.reportDate() == null || r.reportDate().isBefore(EARLIEST)) throw ApiException.validation("reportDate", "Choose a valid report date.");
        Clean c = clean(r);
        if (reports.existsOnDate(projectId, r.reportDate())) {
            throw ApiException.conflict("reportDate", "A report for this date already exists. Edit it instead.");
        }
        UUID id = reports.insert(projectId, r.reportDate(), c.request(), c.work(), c.plan(), admin.id());
        reports.replaceChildren(id, c.manpower(), c.materials());
        syncProjectProgress(projectId, r.reportDate(), r.progressPercentage());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.REPORT_CREATED, "report", id.toString(), projectId,
                Map.of("reportDate", r.reportDate().toString()), ip));
        return reports.findById(id).orElseThrow();
    }

    @Transactional
    public Report update(LiveViewPrincipal admin, UUID reportId, ReportRequest r, String ip) {
        Row row = reports.row(reportId).orElseThrow(ApiException::notFound);
        if (r.reportDate() != null && !r.reportDate().equals(row.reportDate())) {
            throw ApiException.validation("reportDate", "The report date cannot be changed.");
        }
        Clean c = clean(r);
        reports.update(reportId, c.request(), c.work(), c.plan(), admin.id());
        reports.replaceChildren(reportId, c.manpower(), c.materials());
        syncProjectProgress(row.projectId(), row.reportDate(), r.progressPercentage());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.REPORT_UPDATED, "report", reportId.toString(), row.projectId(),
                Map.of("reportDate", row.reportDate().toString()), ip));
        return reports.findById(reportId).orElseThrow();
    }

    /** Decision D6: saving the latest-dated report sets the project's overall progress (an admin can still edit it on the project). */
    private void syncProjectProgress(UUID projectId, LocalDate reportDate, int progress) {
        LocalDate latest = reports.latestDate(projectId).orElse(reportDate);
        if (!reportDate.isBefore(latest)) reports.setProjectProgress(projectId, progress);
    }

    // ------------------------------------------------------------------ cleaning and rules

    private record Clean(ReportRequest request, List<String> work, List<String> plan, List<Manpower> manpower, List<Material> materials) {}

    private Clean clean(ReportRequest r) {
        Map<String, String> errors = new java.util.LinkedHashMap<>();
        List<String> work = lines(r.workCompleted());
        if (work.isEmpty()) errors.put("workCompleted", "Add at least one item of work completed.");
        List<String> plan = lines(r.nextDayPlan());

        List<Manpower> manpower = new ArrayList<>();
        Set<String> roles = new HashSet<>();
        for (Manpower m : r.manpower() == null ? List.<Manpower>of() : r.manpower()) {
            String role = Text.cleanLine(m.role());
            if (role.isBlank()) {
                errors.put("manpower", "Enter the role.");
            } else if (!roles.add(role.toLowerCase(Locale.ROOT))) {
                errors.put("manpower", "Each role can appear only once.");
            }
            manpower.add(new Manpower(role, m.headcount()));
        }
        List<Material> materials = new ArrayList<>();
        for (Material m : r.materials() == null ? List.<Material>of() : r.materials()) {
            String name = Text.cleanLine(m.material());
            String unit = Text.cleanLine(m.unit());
            if (name.isBlank() || unit.isBlank()) errors.put("materials", "Enter the material and the unit.");
            materials.add(new Material(name, m.quantity(), unit));
        }
        if (!errors.isEmpty()) throw ApiException.validation(errors);

        ReportRequest cleaned = new ReportRequest(r.reportDate(), work, manpower, materials, blankToNull(Text.clean(r.siteProgressSummary())),
                r.progressPercentage(), plan, blankToNull(Text.clean(r.remarks())));
        return new Clean(cleaned, work, plan, manpower, materials);
    }

    private static List<String> lines(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in != null) for (String s : in) {
            String c = Text.cleanLine(s);
            if (!c.isBlank()) out.add(c);
        }
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
