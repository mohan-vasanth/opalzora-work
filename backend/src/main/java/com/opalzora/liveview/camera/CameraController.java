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
 * Phase 4F: read-only camera list so the Live tab can show "no camera yet". Cameras cannot be created until Phase 6,
 * so the list is empty today. The camera status and stream endpoints are CCTV integration (Phase 6) and are NOT
 * implemented. Stream addresses and credentials are never read here.
 */
@RestController
public class CameraController {

    /** Matches frontend/src/api/types.ts → Camera. */
    public record Camera(UUID id, String cameraIdentifier, String cameraName, int position, boolean isTestSource) {}

    private final JdbcClient jdbc;
    private final ProjectAccessService access;

    public CameraController(JdbcClient jdbc, ProjectAccessService access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping("/api/projects/{projectId}/cameras")
    public ApiResponse<List<Camera>> list(@AuthenticationPrincipal LiveViewPrincipal user, @PathVariable UUID projectId, HttpServletRequest req) {
        access.requireReadable(user, projectId, req.getRemoteAddr());
        return ApiResponse.ok(jdbc.sql("""
                select id, camera_identifier, camera_name, position, is_test_source
                  from liveview.cameras where project_id = :p and is_active order by position
                """)
                .param("p", projectId)
                .query((rs, n) -> new Camera(rs.getObject("id", UUID.class), rs.getString("camera_identifier"), rs.getString("camera_name"),
                        rs.getInt("position"), rs.getBoolean("is_test_source")))
                .list());
    }
}
