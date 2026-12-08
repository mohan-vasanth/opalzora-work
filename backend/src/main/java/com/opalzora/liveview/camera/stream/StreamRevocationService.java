package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.media.MediaMtxClient;
import com.opalzora.liveview.camera.stream.StreamSessionRepository.PendingKick;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Ends live-view access immediately when it should no longer exist: a camera is disabled, moved or re-pointed, its
 * gateway is revoked, a user is deactivated, or a project changes owner.
 *
 * <p>The database part (marking sessions revoked) runs inside the caller's transaction, so the authentication webhook
 * refuses those tokens from the moment of commit. The media part runs after commit: every session on the affected
 * camera path is disconnected through the media server's kick API. Because the media server does not tell us which
 * session belongs to which token, a revocation briefly interrupts the other viewers of the same camera too; their
 * players simply ask for a new session. A kick that fails stays pending and is retried by the sweeper.
 */
@Service
public class StreamRevocationService {

    private static final Logger log = LoggerFactory.getLogger(StreamRevocationService.class);

    private final StreamingProperties streaming;
    private final StreamSessionRepository sessions;
    private final MediaMtxClient client;
    private final AuditService audit;
    private final Clock clock;

    public StreamRevocationService(StreamingProperties streaming, StreamSessionRepository sessions, MediaMtxClient client,
                                   AuditService audit, Clock clock) {
        this.streaming = streaming;
        this.sessions = sessions;
        this.client = client;
        this.audit = audit;
        this.clock = clock;
    }

    public void revokeCamera(UUID cameraId, String reason) {
        if (!streaming.enabled()) return;
        done(sessions.revokeForCamera(cameraId, clock.instant()), "camera", cameraId, reason);
    }

    public void revokeUser(UUID userId, String reason) {
        if (!streaming.enabled()) return;
        done(sessions.revokeForUser(userId, clock.instant()), "profile", userId, reason);
    }

    public void revokeProject(UUID projectId, String reason) {
        if (!streaming.enabled()) return;
        done(sessions.revokeForProject(projectId, clock.instant()), "project", projectId, reason);
    }

    private void done(int revoked, String entityType, UUID id, String reason) {
        if (revoked == 0) return;
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        details.put("sessions", revoked);
        audit.record(new AuditService.Entry(null, null, AuditAction.STREAM_REVOKED, entityType, id.toString(), null, details, null));
        AfterCommit.run(this::kickPending);
    }

    /** Disconnects the media sessions of every revoked session that is not yet confirmed closed. Safe to repeat. */
    public int kickPending() {
        if (!streaming.enabled()) return 0;
        List<PendingKick> pending = sessions.pendingKicks();
        if (pending.isEmpty()) return 0;
        Set<String> paths = new LinkedHashSet<>();
        pending.forEach(p -> paths.add(p.path()));
        Set<String> kicked = new LinkedHashSet<>();
        for (String path : paths) {
            try {
                client.kickPath(path);
                kicked.add(path);
            } catch (RuntimeException e) {
                log.warn("Disconnecting a revoked viewer failed ({}); it will be retried", e.getClass().getSimpleName());
            }
        }
        List<UUID> ended = pending.stream().filter(p -> kicked.contains(p.path())).map(PendingKick::id).toList();
        sessions.markEnded(ended, clock.instant());
        return ended.size();
    }
}
