package com.opalzora.liveview.photo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PhotoDtos {

    private PhotoDtos() {}

    /** Matches frontend/src/api/types.ts → Photo. {@code url} is a 10-minute signed URL (null only in upload/update responses). */
    public record Photo(UUID id, String url, String caption, LocalDate photoDate, String takenAt, UUID stageId, String stageName) {}

    /** One entry per uploaded file; files are accepted or rejected independently. */
    public record UploadResult(String fileName, String status, String reason, Photo photo) {}

    public record UploadResponse(int created, int rejected, List<UploadResult> results) {}

    public record UpdateRequest(
            @NotBlank(message = "Enter a caption.") @Size(max = 200, message = "Use at most 200 characters.") String caption,
            @NotNull(message = "Choose the date.") LocalDate photoDate,
            UUID stageId) {

        public UpdateRequest {
            caption = caption == null ? null : PhotoService.cleanText(caption);
        }
    }
}
