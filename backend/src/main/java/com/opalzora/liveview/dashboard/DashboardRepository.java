package com.opalzora.liveview.dashboard;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only aggregates for the admin dashboard. One statement, so all four numbers come from the same snapshot. */
@Repository
public class DashboardRepository {

    private static final String SUMMARY = """
            select (select count(*) from liveview.project_photos) as total_photos,
                   (select count(*) from liveview.daily_reports) as total_reports,
                   (select count(*) filter (where status <> 'COMPLETED') from liveview.inspections) as pending_inspections,
                   (select count(*) filter (where status = 'COMPLETED') from liveview.inspections) as completed_inspections
            """;

    private final JdbcClient jdbc;

    public DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public DashboardSummary summary() {
        return jdbc.sql(SUMMARY)
                .query((rs, n) -> new DashboardSummary(
                        rs.getLong("total_photos"), rs.getLong("total_reports"),
                        rs.getLong("pending_inspections"), rs.getLong("completed_inspections")))
                .single();
    }
}
