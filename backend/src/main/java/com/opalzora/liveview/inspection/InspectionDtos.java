package com.opalzora.liveview.inspection;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class InspectionDtos {

    private InspectionDtos() {}

    static final String STAGE_PATTERN = "^(FOUNDATION|REINFORCEMENT|CONCRETE_WORK|MASONRY|PLUMBING|ELECTRICAL)$";
    static final String STATUS_PATTERN = "^(UPCOMING|IN_PROGRESS|COMPLETED)$";

    /** Matches frontend/src/api/types.ts → Inspection (checklist and photos nested). */
    public record Inspection(UUID id, String stage, String status, LocalDate inspectionDate, String inspectedBy, String remarks,
                             List<ChecklistItem> checklist, List<InspectionPhoto> photos) {}

    public record ChecklistItem(UUID id, String item, boolean isCompleted, String remarks) {}

    /** {@code url} is a 10-minute signed URL (null only in upload responses). */
    public record InspectionPhoto(UUID id, String url, String caption) {}

    public record UploadResult(String fileName, String status, String reason, InspectionPhoto photo) {}

    public record UploadResponse(int created, int rejected, List<UploadResult> results) {}

    public record CreateRequest(@NotNull(message = "Choose the stage.") @Pattern(regexp = STAGE_PATTERN, message = "Choose a valid inspection stage.") String stage) {}

    public record UpdateRequest(
            @NotNull(message = "Choose a status.") @Pattern(regexp = STATUS_PATTERN, message = "Choose UPCOMING, IN_PROGRESS or COMPLETED.") String status,
            LocalDate inspectionDate,
            @Size(max = 120, message = "Use at most 120 characters.") String inspectedBy,
            @Size(max = 2000, message = "Use at most 2000 characters.") String remarks) {}

    public record ChecklistRequest(
            @NotBlank(message = "Enter the checklist item.") @Size(max = 200, message = "Use at most 200 characters.") String item,
            Boolean isCompleted,
            @Size(max = 500, message = "Use at most 500 characters.") String remarks) {}
}
