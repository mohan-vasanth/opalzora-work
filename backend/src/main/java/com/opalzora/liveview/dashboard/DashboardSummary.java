package com.opalzora.liveview.dashboard;

/**
 * Whole-system totals for the admin dashboard. Counts only: no ids, names, paths or any per-customer data.
 *
 * @param totalPhotos          rows in liveview.project_photos (the site-photo gallery; inspection photos are separate)
 * @param totalReports         rows in liveview.daily_reports
 * @param pendingInspections   inspections that are not COMPLETED (UPCOMING + IN_PROGRESS)
 * @param completedInspections inspections that are COMPLETED
 */
public record DashboardSummary(long totalPhotos, long totalReports, long pendingInspections, long completedInspections) {}
