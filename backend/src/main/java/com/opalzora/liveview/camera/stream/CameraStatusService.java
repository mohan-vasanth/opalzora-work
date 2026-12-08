package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.camera.stream.CameraStreamRepository.CameraFacts;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.project.ProjectAccessService;
import com.opalzora.liveview.project.ProjectDtos.Project;
import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import com.opalzora.liveview.security.LiveViewPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The camera status a customer sees. READY needs fresh evidence from the site gateway; nothing is ever assumed:
 * <ol>
 *   <li>no usable gateway or no stored sub stream: NOT_CONFIGURED</li>
 *   <li>gateway not online, or silent for longer than the heartbeat timeout: OFFLINE</li>
 *   <li>no camera probe, or a probe older than the health timeout: OFFLINE</li>
 *   <li>otherwise the probe result: READY, ERROR, OFFLINE or NOT_CONFIGURED</li>
 * </ol>
 */
@Service
public class CameraStatusService {

    /** Matches frontend/src/api/types.ts → CameraStatus. */
    public record CameraStatus(UUID cameraId, String state, boolean withinViewingHours, ViewingHours viewingHours, String checkedAt) {}

    private final StreamingProperties streaming;
    private final MediaProperties media;
    private final ProjectAccessService access;
    private final CameraStreamRepository cameras;
    private final ViewingHoursService hours;
    private final Clock clock;

    public CameraStatusService(StreamingProperties streaming, MediaProperties media, ProjectAccessService access,
                               CameraStreamRepository cameras, ViewingHoursService hours, Clock clock) {
        this.streaming = streaming;
        this.media = media;
        this.access = access;
        this.cameras = cameras;
        this.hours = hours;
        this.clock = clock;
    }

    /** Status of one camera for the signed-in user. Not found, not yours, disabled or streaming off: all the same 404. */
    public CameraStatus status(LiveViewPrincipal user, UUID projectId, UUID cameraId, String ip) {
        if (!streaming.enabled()) throw ApiException.notFound();
        Project project = access.requireReadable(user, projectId, ip);
        CameraFacts facts = cameras.find(projectId, cameraId).filter(CameraFacts::active).orElseThrow(ApiException::notFound);
        return build(facts, project.viewingHours());
    }

    /** Status of the project's first enabled camera, for the Home card; null when streaming is off or there is none. */
    public CameraStatus firstStatus(Project project) {
        if (!streaming.enabled()) return null;
        Optional<CameraFacts> first = cameras.firstEnabled(project.id());
        return first.map(f -> build(f, project.viewingHours())).orElse(null);
    }

    CameraStatus build(CameraFacts facts, ViewingHours viewingHours) {
        Instant now = clock.instant();
        return new CameraStatus(facts.id(), derive(facts, now, media), hours.isOpen(viewingHours, now), viewingHours, now.truncatedTo(ChronoUnit.SECONDS).toString());
    }

    /** The status rule on its own, so it can be tested for every state and every staleness boundary. */
    public static String derive(CameraFacts f, Instant now, MediaProperties m) {
        boolean usableGateway = f.gatewayId() != null && !"REVOKED".equals(f.gatewayStatus());
        if (!usableGateway || !f.subSet()) return "NOT_CONFIGURED";
        boolean gatewayFresh = "ONLINE".equals(f.gatewayStatus()) && f.gatewayLastSeen() != null
                && !f.gatewayLastSeen().plus(m.gatewayTimeout()).isBefore(now);
        if (!gatewayFresh) return "OFFLINE";
        boolean probeFresh = f.healthState() != null && f.healthCheckedAt() != null && !f.healthCheckedAt().plus(m.healthTimeout()).isBefore(now);
        if (!probeFresh) return "OFFLINE";
        return switch (f.healthState()) {
            case "READY" -> "READY";
            case "ERROR" -> "ERROR";
            case "NOT_CONFIGURED" -> "NOT_CONFIGURED";
            default -> "OFFLINE";
        };
    }
}
