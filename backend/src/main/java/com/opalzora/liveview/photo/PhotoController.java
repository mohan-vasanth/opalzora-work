package com.opalzora.liveview.photo;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.photo.PhotoDtos.Photo;
import com.opalzora.liveview.photo.PhotoDtos.UploadResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Customer reads go through ProjectAccessService (404 for a project that is not yours); writes are admin-only
 * (/api/admin/** requires ROLE_ADMIN) and need CSRF.
 */
@RestController
public class PhotoController {

    private final PhotoService service;

    public PhotoController(PhotoService service) {
        this.service = service;
    }

    @GetMapping("/api/projects/{projectId}/photo-dates")
    public ApiResponse<List<LocalDate>> dates(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        return ApiResponse.ok(service.dates(user, projectId, req.getRemoteAddr()));
    }

    @GetMapping("/api/projects/{projectId}/photos")
    public ApiResponse<List<Photo>> list(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                         @RequestParam(required = false) UUID stageId, HttpServletRequest req) {
        return ApiResponse.ok(service.list(user, projectId, date, stageId, req.getRemoteAddr()));
    }

    @PostMapping(path = "/api/admin/projects/{projectId}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UploadResponse> upload(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID projectId,
                                              @RequestParam("files") List<MultipartFile> files,
                                              @RequestParam("photoDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate photoDate,
                                              @RequestParam(value = "stageId", required = false) UUID stageId,
                                              @RequestParam(value = "takenAt", required = false) @DateTimeFormat(pattern = "HH:mm") LocalTime takenAt,
                                              @RequestParam(value = "captions", required = false, defaultValue = "") List<String> captions,
                                              HttpServletRequest req) {
        return ApiResponse.ok(service.upload(admin, projectId, photoDate, stageId, takenAt, files, captions, req.getRemoteAddr()));
    }

    @PutMapping("/api/admin/photos/{photoId}")
    public ApiResponse<Photo> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID photoId,
                                     @Valid @RequestBody PhotoDtos.UpdateRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.update(admin, photoId, body, req.getRemoteAddr()));
    }

    @DeleteMapping("/api/admin/photos/{photoId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID photoId, HttpServletRequest req) {
        service.delete(admin, photoId, req.getRemoteAddr());
        return ApiResponse.ok(null);
    }
}
