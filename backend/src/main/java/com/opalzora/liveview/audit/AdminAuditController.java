package com.opalzora.liveview.audit;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin-only view of the audit trail (/api/admin/** requires ROLE_ADMIN, from the database). */
@RestController
@Validated
@RequestMapping("/api/admin/audit-logs")
public class AdminAuditController {

    private final AuditService audit;

    public AdminAuditController(AuditService audit) {
        this.audit = audit;
    }

    @GetMapping
    public ApiResponse<List<AuditService.LogRow>> recent(
            @AuthenticationPrincipal LiveViewPrincipal admin,
            @RequestParam(required = false) UUID projectId,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            HttpServletRequest req) {
        List<AuditService.LogRow> rows = audit.recent(projectId, actorId, limit);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.AUDIT_LOG_VIEWED, "audit_logs", null, projectId,
                Map.of("limit", limit), req.getRemoteAddr()));
        return ApiResponse.ok(rows);
    }
}
