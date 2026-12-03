package com.opalzora.liveview.inspection;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.inspection.InspectionDtos.ChecklistItem;
import com.opalzora.liveview.inspection.InspectionDtos.Inspection;
import com.opalzora.liveview.inspection.InspectionDtos.UploadResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Customer reads go through ProjectAccessService (404 for a project that is not yours); every write is admin-only and needs CSRF. */
@RestController
public class InspectionController {

    private final InspectionService service;

    public InspectionController(InspectionService service) {
        this.service = service;
    }

    @GetMapping("/api/projects/{projectId}/inspections")
    public ApiResponse<List<Inspection>> list(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        return ApiResponse.ok(service.list(user, projectId, req.getRemoteAddr()));
    }

    @GetMapping("/api/admin/inspections/{inspectionId}")
    public ApiResponse<Inspection> get(@PathVariable UUID inspectionId) {
        return ApiResponse.ok(service.get(inspectionId));
    }

    @PostMapping("/api/admin/projects/{projectId}/inspections")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Inspection> create(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID projectId,
                                          @Valid @RequestBody InspectionDtos.CreateRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.create(admin, projectId, body.stage(), req.getRemoteAddr()));
    }

    @PutMapping("/api/admin/inspections/{inspectionId}")
    public ApiResponse<Inspection> update(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID inspectionId,
                                          @Valid @RequestBody InspectionDtos.UpdateRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.update(admin, inspectionId, body, req.getRemoteAddr()));
    }

    @PostMapping("/api/admin/inspections/{inspectionId}/checklist")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ChecklistItem> addChecklist(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID inspectionId,
                                                   @Valid @RequestBody InspectionDtos.ChecklistRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.addChecklist(admin, inspectionId, body, req.getRemoteAddr()));
    }

    @PutMapping("/api/admin/checklist/{checklistId}")
    public ApiResponse<ChecklistItem> updateChecklist(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID checklistId,
                                                      @Valid @RequestBody InspectionDtos.ChecklistRequest body, HttpServletRequest req) {
        return ApiResponse.ok(service.updateChecklist(admin, checklistId, body, req.getRemoteAddr()));
    }

    @DeleteMapping("/api/admin/checklist/{checklistId}")
    public ApiResponse<Void> deleteChecklist(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID checklistId, HttpServletRequest req) {
        service.deleteChecklist(admin, checklistId, req.getRemoteAddr());
        return ApiResponse.ok(null);
    }

    @PostMapping(path = "/api/admin/inspections/{inspectionId}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UploadResponse> uploadPhotos(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID inspectionId,
                                                    @RequestParam("files") List<MultipartFile> files,
                                                    @RequestParam(value = "captions", required = false, defaultValue = "") List<String> captions,
                                                    HttpServletRequest req) {
        return ApiResponse.ok(service.uploadPhotos(admin, inspectionId, files, captions, req.getRemoteAddr()));
    }

    @DeleteMapping("/api/admin/inspection-photos/{photoId}")
    public ApiResponse<Void> deletePhoto(@AuthenticationPrincipal LiveViewPrincipal admin, @PathVariable UUID photoId, HttpServletRequest req) {
        service.deletePhoto(admin, photoId, req.getRemoteAddr());
        return ApiResponse.ok(null);
    }
}
