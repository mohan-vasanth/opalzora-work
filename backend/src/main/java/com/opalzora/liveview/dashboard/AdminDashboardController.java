package com.opalzora.liveview.dashboard;

import com.opalzora.liveview.common.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin-only dashboard totals (/api/admin/** requires ROLE_ADMIN, read from the database on every request). */
@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController {

    private final DashboardRepository repository;

    public AdminDashboardController(DashboardRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/summary")
    public ApiResponse<DashboardSummary> summary(HttpServletResponse res) {
        res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ApiResponse.ok(repository.summary());
    }
}
