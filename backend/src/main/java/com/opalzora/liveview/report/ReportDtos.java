package com.opalzora.liveview.report;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ReportDtos {

    private ReportDtos() {}

    /** Matches frontend/src/api/types.ts → ReportListItem. */
    public record ReportListItem(UUID id, LocalDate reportDate, int number) {}

    public record Manpower(
            @NotBlank(message = "Enter the role.") @Size(max = 60, message = "Use at most 60 characters.") String role,
            @NotNull(message = "Enter the head count.") @Min(value = 0, message = "Use 0 to 500.") @Max(value = 500, message = "Use 0 to 500.") Integer headcount) {}

    public record Material(
            @NotBlank(message = "Enter the material.") @Size(max = 100, message = "Use at most 100 characters.") String material,
            @NotNull(message = "Enter the quantity.") @DecimalMin(value = "0", message = "Use 0 or more.")
            @DecimalMax(value = "9999999999.99", message = "Enter a smaller quantity.") BigDecimal quantity,
            @NotBlank(message = "Enter the unit.") @Size(max = 20, message = "Use at most 20 characters.") String unit) {}

    /** Matches frontend/src/api/types.ts → Report. Attachments are not implemented yet, so the list is always empty. */
    public record Report(
            UUID id, LocalDate reportDate, int number, List<String> workCompleted, List<Manpower> manpower, List<Material> materials,
            String siteProgressSummary, int progressPercentage, List<String> nextDayPlan, String remarks, List<Object> attachments) {}

    /** Create and update share one shape. {@code reportDate} is required on create and cannot change on update. */
    public record ReportRequest(
            LocalDate reportDate,
            @NotEmpty(message = "Add at least one item of work completed.") @Size(max = 30, message = "Use at most 30 items.")
            List<@NotBlank(message = "Items cannot be empty.") @Size(max = 300, message = "Use at most 300 characters per item.") String> workCompleted,
            @Size(max = 20, message = "Use at most 20 roles.") List<@Valid Manpower> manpower,
            @Size(max = 50, message = "Use at most 50 materials.") List<@Valid Material> materials,
            @Size(max = 1000, message = "Use at most 1000 characters.") String siteProgressSummary,
            @NotNull(message = "Enter the progress.") @Min(value = 0, message = "Use 0 to 100.") @Max(value = 100, message = "Use 0 to 100.") Integer progressPercentage,
            @Size(max = 30, message = "Use at most 30 items.")
            List<@NotBlank(message = "Items cannot be empty.") @Size(max = 300, message = "Use at most 300 characters per item.") String> nextDayPlan,
            @Size(max = 2000, message = "Use at most 2000 characters.") String remarks) {}
}
