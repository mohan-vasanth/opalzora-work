package com.opalzora.liveview.project;

import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AdminProjectDtos {

    private AdminProjectDtos() {}

    static final String STATUS_PATTERN = "^(PLANNED|ACTIVE|ON_HOLD|COMPLETED)$";
    static final String CLOCK_PATTERN = "^([01][0-9]|2[0-3]):[0-5][0-9]$";

    public record AdminProject(
            UUID id, UUID customerId, String customerName, String projectName, String projectLocation, String projectType,
            Integer builtUpAreaSqft, LocalDate startDate, LocalDate expectedCompletionDate, String status,
            int progressPercentage, ViewingHours viewingHours, String createdAt) {}

    public record Page(List<AdminProject> items, long total, int page, int size) {}

    /** Create and full update share one shape; optional fields fall back to the defaults below. */
    public record ProjectRequest(
            @NotNull(message = "Choose the customer.") UUID customerId,
            @NotBlank(message = "Enter the project name.") @Size(max = 150, message = "Use at most 150 characters.") String projectName,
            @NotBlank(message = "Enter the project location.") @Size(max = 200, message = "Use at most 200 characters.") String projectLocation,
            @Size(max = 80, message = "Use at most 80 characters.") String projectType,
            @Positive(message = "Enter a positive area.") @Max(value = 10_000_000, message = "Enter a smaller area.") Integer builtUpAreaSqft,
            LocalDate startDate,
            LocalDate expectedCompletionDate,
            @Pattern(regexp = STATUS_PATTERN, message = "Choose PLANNED, ACTIVE, ON_HOLD or COMPLETED.") String status,
            @Min(value = 0, message = "Use 0 to 100.") @Max(value = 100, message = "Use 0 to 100.") Integer progressPercentage,
            @Pattern(regexp = CLOCK_PATTERN, message = "Use HH:mm, for example 09:00.") String viewingStart,
            @Pattern(regexp = CLOCK_PATTERN, message = "Use HH:mm, for example 17:00.") String viewingEnd,
            @Size(max = 64, message = "Use at most 64 characters.") String timezone) {

        public ProjectRequest {
            projectName = projectName == null ? null : projectName.strip();
            projectLocation = projectLocation == null ? null : projectLocation.strip();
            projectType = projectType == null || projectType.isBlank() ? null : projectType.strip();
        }
    }

    public record StatusRequest(@NotNull(message = "Choose a status.")
                                @Pattern(regexp = STATUS_PATTERN, message = "Choose PLANNED, ACTIVE, ON_HOLD or COMPLETED.") String status) {}

    public record StageRequest(
            @Size(min = 1, max = 80, message = "Use 1 to 80 characters.") String name,
            @Pattern(regexp = "^(UPCOMING|IN_PROGRESS|COMPLETED)$", message = "Choose UPCOMING, IN_PROGRESS or COMPLETED.") String status) {}
}
