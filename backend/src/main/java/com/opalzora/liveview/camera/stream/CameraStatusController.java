package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.camera.stream.CameraStatusService.CameraStatus;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Camera status for the Live page. Same project access gate as every other /api/projects/{id}/… endpoint. */
@RestController
public class CameraStatusController {

    private final CameraStatusService service;

    public CameraStatusController(CameraStatusService service) {
        this.service = service;
    }

    @GetMapping("/api/projects/{projectId}/cameras/{cameraId}/status")
    public ApiResponse<CameraStatus> status(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId,
                                            @PathVariable UUID cameraId, HttpServletRequest req) {
        return ApiResponse.ok(service.status(user, projectId, cameraId, req.getRemoteAddr()));
    }
}
