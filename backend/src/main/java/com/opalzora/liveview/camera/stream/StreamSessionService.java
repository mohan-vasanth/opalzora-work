package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.media.IceServerService;
import com.opalzora.liveview.camera.media.IceServerService.IceServer;
import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.camera.stream.CameraStreamRepository.CameraFacts;
import com.opalzora.liveview.camera.stream.StreamSessionRepository.Owned;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.ErrorCode;
import com.opalzora.liveview.project.ProjectAccessService;
import com.opalzora.liveview.project.ProjectDtos.Project;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Issues and ends live-view sessions. Every decision is made on the server from the database; ids sent by the browser
 * are never trusted. The token is returned once and only its SHA-256 hash is stored. It can start a session for five
 * minutes (configurable); the media session then lasts at most {@code session-max} and never past the end of the
 * project's viewing hours.
 */
@Service
public class StreamSessionService {

    /** Returned to the browser exactly once. */
    public record Grant(UUID sessionId, String quality, String path, String whepUrl, String hlsUrl, String token,
                        List<IceServer> iceServers, String tokenExpiresAt, String sessionEndsAt, boolean isTestSource) {
        @Override
        public String toString() {
            return "Grant[sessionId=" + sessionId + ", quality=" + quality + ", token=<redacted>]";
        }
    }

    private static final Set<String> OUTCOMES = Set.of("STARTED", "FAILED", "FALLBACK");
    private static final Set<String> PROTOCOLS = Set.of("WEBRTC", "HLS");

    private final StreamingProperties streaming;
    private final MediaProperties media;
    private final ProjectAccessService access;
    private final CameraStreamRepository cameras;
    private final StreamSessionRepository sessions;
    private final StreamTokenService tokens;
    private final ViewingHoursService hours;
    private final IceServerService ice;
    private final AuditService audit;
    private final RateLimiter limiter;
    private final Clock clock;

    public StreamSessionService(StreamingProperties streaming, MediaProperties media, ProjectAccessService access,
                                CameraStreamRepository cameras, StreamSessionRepository sessions, StreamTokenService tokens,
                                ViewingHoursService hours, IceServerService ice, AuditService audit, RateLimiter limiter, Clock clock) {
        this.streaming = streaming;
        this.media = media;
        this.access = access;
        this.cameras = cameras;
        this.sessions = sessions;
        this.tokens = tokens;
        this.hours = hours;
        this.ice = ice;
        this.audit = audit;
        this.limiter = limiter;
        this.clock = clock;
    }

    /**
     * Not transactional on purpose: a refusal writes its STREAM_DENIED audit row and then throws, and that row must
     * survive the exception.
     */
    public Grant grant(LiveViewPrincipal user, UUID projectId, UUID cameraId, String qualityText, String ip) {
        if (!streaming.enabled()) throw ApiException.notFound();
        try {
            return doGrant(user, projectId, cameraId, qualityText, ip);
        } catch (ApiException e) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reason", e.code().name());
            audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.STREAM_DENIED, "camera", cameraId.toString(), null, details, ip));
            throw e;
        }
    }

    private Grant doGrant(LiveViewPrincipal user, UUID projectId, UUID cameraId, String qualityText, String ip) {
        limiter.check("stream-grant:" + user.id(), 30, Duration.ofMinutes(1));
        Project project = access.requireReadable(user, projectId, ip);
        CameraFacts facts = cameras.find(projectId, cameraId).filter(CameraFacts::active).orElseThrow(ApiException::notFound);

        String quality = qualityText == null || qualityText.isBlank() ? "SUB" : qualityText.strip().toUpperCase();
        if (!quality.equals("SUB") && !quality.equals("MAIN")) throw ApiException.validation("quality", "Choose SUB or MAIN.");
        if (quality.equals("MAIN") && !(facts.mainEnabled() && facts.mainSet())) {
            throw ApiException.validation("quality", "This camera has no full-quality stream.");
        }

        Instant now = clock.instant();
        Instant windowEnd = hours.closesAt(project.viewingHours(), now).orElseThrow(() -> new ApiException(ErrorCode.OUTSIDE_VIEWING_HOURS));
        if (!"READY".equals(CameraStatusService.derive(facts, now, media))) throw new ApiException(ErrorCode.CAMERA_UNAVAILABLE);

        if (sessions.countActiveForUser(user.id(), now, media.tokenTtl()) >= media.maxSessionsPerUser()
                || sessions.countActiveForCamera(cameraId, now, media.tokenTtl()) >= media.maxSessionsPerCamera()) {
            throw new ApiException(ErrorCode.RATE_LIMITED, "Too many live views are open. Close one and try again.", null, 30L);
        }

        StreamTokenService.Token token = tokens.generate();
        Instant sessionEnd = min(now.plus(media.sessionMax()), windowEnd);
        Instant tokenDeadline = min(now.plus(media.tokenTtl()), sessionEnd);
        UUID sessionId = sessions.insert(user.id(), cameraId, projectId, quality, token.hash(), now, sessionEnd);

        String path = facts.gatewayPath() + "-" + quality.toLowerCase();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("cameraId", cameraId.toString());
        details.put("quality", quality);
        audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.STREAM_GRANTED, "stream_session", sessionId.toString(), projectId, details, ip));
        return new Grant(sessionId, quality, path,
                MediaProperties.trimSlash(media.whepBaseUrl()) + "/" + path + "/whep",
                MediaProperties.trimSlash(media.hlsBaseUrl()) + "/" + path + "/index.m3u8",
                token.value(), ice.forSession(sessionId), iso(tokenDeadline), iso(sessionEnd), facts.testSource());
    }

    /** The owner ends their own session, which frees the slot. Anything else is "not found". */
    public void end(LiveViewPrincipal user, UUID projectId, UUID cameraId, UUID sessionId, String ip) {
        if (!streaming.enabled()) throw ApiException.notFound();
        access.requireReadable(user, projectId, ip);
        Owned s = owned(user, projectId, cameraId, sessionId);
        if (sessions.end(s.id(), clock.instant())) {
            audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.STREAM_SESSION_ENDED, "stream_session", sessionId.toString(),
                    projectId, Map.of("cameraId", cameraId.toString()), ip));
        }
    }

    /** The player reports how a session went. Owner only; values are restricted to a fixed list. */
    public void report(LiveViewPrincipal user, UUID projectId, UUID cameraId, UUID sessionId, String outcome, String protocol, Integer startupMs, String ip) {
        if (!streaming.enabled()) throw ApiException.notFound();
        limiter.check("stream-event:" + user.id(), 60, Duration.ofMinutes(1));
        access.requireReadable(user, projectId, ip);
        Owned s = owned(user, projectId, cameraId, sessionId);
        String o = outcome == null ? "" : outcome.strip().toUpperCase();
        String p = protocol == null ? "" : protocol.strip().toUpperCase();
        if (!OUTCOMES.contains(o)) throw ApiException.validation("outcome", "Use STARTED, FAILED or FALLBACK.");
        if (!PROTOCOLS.contains(p)) throw ApiException.validation("protocol", "Use WEBRTC or HLS.");
        if (startupMs != null && (startupMs < 0 || startupMs > 120_000)) throw ApiException.validation("startupMs", "Use 0 to 120000.");
        sessions.setOutcome(s.id(), p, startupMs, o);
    }

    private Owned owned(LiveViewPrincipal user, UUID projectId, UUID cameraId, UUID sessionId) {
        Optional<Owned> s = sessions.findOwned(sessionId, cameraId, projectId);
        return s.filter(x -> x.userId().equals(user.id())).orElseThrow(ApiException::notFound);
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static String iso(Instant t) {
        return t.truncatedTo(ChronoUnit.SECONDS).toString();
    }
}
