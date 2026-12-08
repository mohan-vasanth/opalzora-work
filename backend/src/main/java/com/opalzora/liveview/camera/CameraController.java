package com.opalzora.liveview.camera;

import com.opalzora.liveview.common.ApiResponse;
import com.opalzora.liveview.project.ProjectAccessService;
import com.opalzora.liveview.security.LiveViewPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 4F: read-only camera list so the Live tab can show "no camera yet". The camera status and stream endpoints
 * are CCTV integration (not built yet) and are NOT implemented. Stream addresses and credentials are never read here.
 *
 * <p>Customers see a camera only while it is enabled by an admin AND live streaming is switched on
 * ({@code liveview.streaming.enabled}). While streaming is off the list is empty, so the existing "no camera is
 * connected yet" screen shows instead of a player that could never start. The Home camera count
 * ({@code ProjectRepository.activeCameraCount}) applies the same rule so the two always agree.
 */
@RestController
public class CameraController {

    /** Matches frontend/src/api/types.ts → Camera. */
    public record Camera(UUID id, String cameraIdentifier, String cameraName, int position, boolean isTestSource) {}

    private final JdbcClient jdbc;
    private final ProjectAccessService access;
    private final StreamingProperties streaming;

    public CameraController(JdbcClient jdbc, ProjectAccessService access, StreamingProperties streaming) {
        this.jdbc = jdbc;
        this.access = access;
        this.streaming = streaming;
    }

    @GetMapping("/api/projects/{projectId}/cameras")
    public ApiResponse<List<Camera>> list(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        access.requireReadable(user, projectId, req.getRemoteAddr());
        return ApiResponse.ok(jdbc.sql("""
                select id, camera_identifier, camera_name, position, is_test_source
                  from liveview.cameras where project_id = :p and is_active and :streaming order by position
                """)
                .param("p", projectId)
                .param("streaming", streaming.enabled())
                .query((rs, n) -> new Camera(rs.getObject("id", UUID.class), rs.getString("camera_identifier"), rs.getString("camera_name"),
                        rs.getInt("position"), rs.getBoolean("is_test_source")))
                .list());
    }
}
