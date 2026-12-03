package com.opalzora.liveview.report;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.report.ReportDtos.Report;
import com.opalzora.liveview.report.ReportDtos.ReportListItem;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Customer reads go through ProjectAccessService (404 for a project that is not yours); writes are admin-only and need CSRF. */
@RestController
public class ReportController {

    private final ReportService service;

    public ReportController(ReportService service) {
        this.service = service;
    }

    @GetMapping("/api/projects/{projectId}/reports")
    public ApiResponse<List<ReportListItem>> list(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        return ApiResponse.ok(service.list(user, projectId, req.getRemoteAddr()));
    }

    @GetMapping("/api/projects/{projectId}/reports/{date}")
    public ApiResponse<Report> get(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, @PathVariable LocalDate date,
                                   HttpServletRequest req) {
        return ApiResponse.ok(service.get(user, projectId, date, req.getRemoteAddr()));
    }

    @PostMapping("/api/admin/projects/{projectId}/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Report> create(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID projectId,
                                      @Valid @RequestBody ReportDtos.ReportRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.create(admin, projectId, body, req.getRemoteAddr()));
    }

    @PutMapping("/api/admin/reports/{reportId}")
    public ApiResponse<Report> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID reportId,
                                      @Valid @RequestBody ReportDtos.ReportRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.update(admin, reportId, body, req.getRemoteAddr()));
    }
}
