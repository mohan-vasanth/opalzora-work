package com.opalzora.liveview.camera.stream;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.camera.stream.StreamSessionRepository.SessionView;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Decides MediaMTX's authentication calls. MediaMTX asks once per WebRTC or HLS session (not per segment) and closes
 * the session at the {@code expireAt} we return, so that time is the end of the session.
 *
 * <p>Rules, all checked against the database at the moment of the call:
 * <ul>
 *   <li>{@code read} is allowed only for a live, unrevoked session token, for exactly the path it was issued for, while
 *       the camera is still enabled, the user may still see the project, and the viewing hours are open;</li>
 *   <li>the token must still be inside its start deadline (default 5 minutes after issue, never past the session end);</li>
 *   <li>a session issued before the user's {@code tokens_valid_after} cut-off (password change or reset) is refused, and a
 *       session revoked by logout, password change, reset, deactivation, camera or project changes ({@code revoked_at}) is refused;</li>
 *   <li>{@code api} is allowed only with the service account; {@code publish}, {@code playback}, {@code metrics} and
 *       {@code pprof} are always refused.</li>
 * </ul>
 * An allow always carries a valid future {@code expireAt}: MediaMTX treats a 2xx with an unreadable body as "allowed
 * without expiry", so the controller never sends one.
 */
@Service
public class MediaAuthService {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(String user, String password, String token, String ip, String action, String path, String protocol,
                          String id, String query, String userAgent) {
        @Override
        public String toString() {
            return "Request[action=" + action + ", protocol=" + protocol + ", credentials=<redacted>]";
        }
    }

    /** {@code expireAt} is null only for an API call, which has no session. */
    public record Decision(boolean allowed, Instant expireAt) {
        static Decision deny() {
            return new Decision(false, null);
        }
    }

    private final MediaProperties media;
    private final StreamTokenService tokens;
    private final StreamSessionRepository sessions;
    private final ViewingHoursService hours;
    private final AuditService audit;
    private final Clock clock;

    public MediaAuthService(MediaProperties media, StreamTokenService tokens, StreamSessionRepository sessions,
                            ViewingHoursService hours, AuditService audit, Clock clock) {
        this.media = media;
        this.tokens = tokens;
        this.sessions = sessions;
        this.hours = hours;
        this.audit = audit;
        this.clock = clock;
    }

    public Decision authorize(Request r) {
        String action = r.action() == null ? "" : r.action().strip().toLowerCase();
        return switch (action) {
            case "api" -> apiCredentialsOk(r) ? new Decision(true, null) : Decision.deny();
            case "read" -> authorizeRead(r);
            default -> Decision.deny();
        };
    }

    private Decision authorizeRead(Request r) {
        byte[] hash = tokens.hashIfWellFormed(r.token());
        if (hash == null) return Decision.deny();
        Optional<SessionView> found = sessions.findByTokenHash(hash);
        if (found.isEmpty()) return Decision.deny();
        SessionView s = found.get();
        Instant now = clock.instant();

        String reason = refusal(s, r, now);
        if (reason != null) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("reason", reason);
            details.put("source", "media-server");
            audit.record(new AuditService.Entry(s.userId(), null, AuditAction.STREAM_DENIED, "stream_session", s.id().toString(), s.projectId(), details, r.ip()));
            return Decision.deny();
        }
        Instant windowEnd = hours.closesAt(s.hours(), now).orElse(now);
        Instant expireAt = (s.expiresAt().isBefore(windowEnd) ? s.expiresAt() : windowEnd).truncatedTo(ChronoUnit.SECONDS);
        if (!expireAt.isAfter(now.plusSeconds(1))) return Decision.deny();
        sessions.markStarted(s.id(), r.protocol(), r.ip(), r.userAgent(), now);
        return new Decision(true, expireAt);
    }

    private String refusal(SessionView s, Request r, Instant now) {
        if (s.revokedAt() != null || s.endedAt() != null) return "REVOKED";
        // Everything issued before the user's token cut-off (password change or reset) is dead, whether or not a revoke ran.
        if (s.tokensValidAfter() != null && s.issuedAt().isBefore(s.tokensValidAfter())) return "REVOKED";
        if (!s.cameraActive() || !s.userAllowed()) return "NO_LONGER_ALLOWED";
        if (r.path() == null || !s.path().equals(r.path())) return "WRONG_PATH";
        Instant deadline = s.issuedAt().plus(media.tokenTtl());
        if (s.expiresAt().isBefore(deadline)) deadline = s.expiresAt();
        if (!now.isBefore(deadline)) return "TOKEN_EXPIRED";
        if (!hours.isOpen(s.hours(), now)) return "OUTSIDE_VIEWING_HOURS";
        return null;
    }

    private boolean apiCredentialsOk(Request r) {
        if (media.blank(media.apiUser()) || media.blank(media.apiPassword())) return false;
        if (r.user() == null || r.password() == null) return false;
        boolean user = MessageDigest.isEqual(StreamTokenService.sha256(r.user()), StreamTokenService.sha256(media.apiUser()));
        boolean pass = MessageDigest.isEqual(StreamTokenService.sha256(r.password()), StreamTokenService.sha256(media.apiPassword()));
        return user & pass; // both comparisons always run
    }

    /** Longest a freshly issued token may be used to start a session (exposed for tests and the sweeper). */
    public Duration tokenTtl() {
        return media.tokenTtl();
    }
}
