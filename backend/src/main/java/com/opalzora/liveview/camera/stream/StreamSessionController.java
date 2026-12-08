package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.camera.stream.StreamSessionService.Grant;
import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Live-view sessions. Cookie authentication and CSRF apply like every other write. The response to a grant carries the
 * token once with Cache-Control: no-store; it is never logged and never audited.
 */
@RestController
@Validated
public class StreamSessionController {

    public record GrantRequest(@Size(max = 8) String quality) {}

    public record EventRequest(@Size(max = 16) String outcome, @Size(max = 16) String protocol,
                               @Min(0) @Max(120000) Integer startupMs) {}

    private final StreamSessionService service;

    public StreamSessionController(StreamSessionService service) {
        this.service = service;
    }

    @PostMapping("/api/projects/{projectId}/cameras/{cameraId}/stream-sessions")
    public ResponseEntity<ApiResponse<Grant>> grant(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId,
                                                    @PathVariable UUID cameraId, @Valid @RequestBody(required = false) GrantRequest body,
                                                    HttpServletRequest req) {
        Grant grant = service.grant(user, projectId, cameraId, body == null ? null : body.quality(), req.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).header("Cache-Control", "no-store").body(ApiResponse.ok(grant));
    }

    @DeleteMapping("/api/projects/{projectId}/cameras/{cameraId}/stream-sessions/{sessionId}")
    public ApiResponse<Void> end(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId,
                                 @PathVariable UUID cameraId, @PathVariable UUID sessionId, HttpServletRequest req) {
        service.end(user, projectId, cameraId, sessionId, req.getRemoteAddr());
        return ApiResponse.ok(null); // the standard envelope, like every other endpoint the browser calls
    }

    @PostMapping("/api/projects/{projectId}/cameras/{cameraId}/stream-sessions/{sessionId}/events")
    public ApiResponse<Void> event(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId,
                                   @PathVariable UUID cameraId, @PathVariable UUID sessionId, @Valid @RequestBody EventRequest body,
                                   HttpServletRequest req) {
        service.report(user, projectId, cameraId, sessionId, body.outcome(), body.protocol(), body.startupMs(), req.getRemoteAddr());
        return ApiResponse.ok(null);
    }
}
