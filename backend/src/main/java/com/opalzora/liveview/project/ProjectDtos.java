package com.opalzora.liveview.project;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** JSON shapes matching frontend/src/api/types.ts. */
public final class ProjectDtos {

    private ProjectDtos() {}

    public record ProjectListItem(UUID id, String projectName, String projectLocation, String status, String timezone) {}

    public record ViewingHours(String start, String end, String timezone) {}

    public record Project(
            UUID id,
            String projectName,
            String projectLocation,
            String status,
            String timezone,
            String customerName,
            String projectType,
            Integer builtUpAreaSqft,
            LocalDate startDate,
            LocalDate expectedCompletionDate,
            int progressPercentage,
            ViewingHours viewingHours) {}

    public record Stage(UUID id, String name, int position, String status, LocalDate startedOn, LocalDate completedOn) {}

    public record Contact(String phone, String address) {}

    public record LatestPhotoDay(LocalDate date, int count, String firstCaption) {}

    public record LatestReport(LocalDate date, int number, int progressPercentage) {}

    public record LatestInspection(String stage, LocalDate date) {}

    /**
     * Home screen data. cameraStatus (Phase 6) and previewPhoto (signed Storage URL, Phase 5) are null
     * until those modules exist; the frontend already shows honest states for null.
     */
    public record HomeSummary(
            Project project,
            List<Stage> stages,
            Contact contact,
            int cameraCount,
            Object cameraStatus,
            LatestPhotoDay latestPhotoDay,
            LatestReport latestReport,
            LatestInspection latestInspection,
            Object previewPhoto) {}
}
