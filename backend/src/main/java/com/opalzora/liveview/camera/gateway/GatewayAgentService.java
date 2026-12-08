package com.opalzora.liveview.camera.gateway;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.StreamKind;
import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.crypto.CameraCredentialCipher;
import com.opalzora.liveview.camera.crypto.CameraKeyring;
import com.opalzora.liveview.camera.crypto.CredentialCryptoException;
import com.opalzora.liveview.camera.gateway.CameraHealthRepository.Previous;
import com.opalzora.liveview.camera.gateway.CameraHealthRepository.Probe;
import com.opalzora.liveview.camera.gateway.GatewayAgentRepository.Metrics;
import com.opalzora.liveview.camera.gateway.GatewayAgentRepository.SealedSource;
import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.camera.stream.StreamTokenService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Everything a site gateway may do: fetch its camera addresses and report its health.
 *
 * <p>This class contains the <b>only</b> place a stored camera address is decrypted ({@link #config}). The plaintext
 * goes into that one response (HTTPS or the private tunnel, {@code no-store}) and nowhere else: it is not logged, not
 * audited (only a count is), and never part of any customer or admin response. A gateway sees only its own cameras.
 */
@Service
public class GatewayAgentService {

    private static final Logger log = LoggerFactory.getLogger(GatewayAgentService.class);
    private static final Pattern AGENT_TOKEN = Pattern.compile("^lvgw_[A-Za-z0-9_-]{43}$");
    private static final Pattern ADDRESS_IN_TEXT = Pattern.compile("(?i)rtsps?://\\S+");

    public record ConfigCamera(UUID cameraId, String path, String kind, String sourceUrl) {
        @Override
        public String toString() {
            return "ConfigCamera[cameraId=" + cameraId + ", path=" + path + ", sourceUrl=<redacted>]";
        }
    }

    public record Config(UUID gatewayId, String generatedAt, List<ConfigCamera> cameras) {}

    private final StreamingProperties streaming;
    private final MediaProperties media;
    private final GatewayAgentRepository gateways;
    private final CameraHealthRepository health;
    private final CameraCredentialCipher cipher;
    private final CameraKeyring keyring;
    private final StreamTokenService tokens;
    private final AuditService audit;
    private final RateLimiter limiter;
    private final Clock clock;

    public GatewayAgentService(StreamingProperties streaming, MediaProperties media, GatewayAgentRepository gateways,
                               CameraHealthRepository health, CameraCredentialCipher cipher, CameraKeyring keyring,
                               StreamTokenService tokens, AuditService audit, RateLimiter limiter, Clock clock) {
        this.streaming = streaming;
        this.media = media;
        this.gateways = gateways;
        this.health = health;
        this.cipher = cipher;
        this.keyring = keyring;
        this.tokens = tokens;
        this.audit = audit;
        this.limiter = limiter;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ authentication

    /** A new agent token for the gateway; the previous one stops working. Shown to the admin once, stored only as a hash. */
    public String issueToken(UUID gatewayId, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-gateway-token:" + admin.id(), 20, Duration.ofMinutes(15));
        if (!gateways.exists(gatewayId)) throw ApiException.notFound();
        if (gateways.isRevoked(gatewayId)) throw ApiException.conflict(null, "A revoked gateway cannot receive a token.");
        StreamTokenService.Token t = tokens.generate("lvgw_");
        if (!gateways.storeTokenHash(gatewayId, t.hash())) throw ApiException.conflict(null, "A revoked gateway cannot receive a token.");
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.GATEWAY_TOKEN_ISSUED, "site_gateway", gatewayId.toString(), null, Map.of(), ip));
        return t.value();
    }

    /** The gateway behind a presented bearer token, or empty. Never throws for a bad token. */
    public Optional<GatewayPrincipal> authenticate(String presented) {
        if (!streaming.enabled() || presented == null || !AGENT_TOKEN.matcher(presented).matches()) return Optional.empty();
        return gateways.findByTokenHash(StreamTokenService.sha256(presented)).map(g -> new GatewayPrincipal(g.id(), g.siteId(), g.name()));
    }

    // ------------------------------------------------------------------ config (the only decrypt path)

    public Config config(GatewayPrincipal gw, String ip) {
        if (!streaming.enabled()) throw ApiException.notFound();
        limiter.check("gateway-config:" + gw.gatewayId(), 12, Duration.ofMinutes(1));
        List<ConfigCamera> out = new ArrayList<>();
        if (keyring.hasActiveKey()) {
            for (SealedSource s : gateways.sealedSourcesOf(gw.gatewayId())) {
                try {
                    StreamKind kind = StreamKind.valueOf(s.kind());
                    String url = cipher.open(s.cameraId(), kind, s.ciphertext(), s.nonce(), s.keyVersion());
                    out.add(new ConfigCamera(s.cameraId(), s.gatewayPath() + "-" + s.kind().toLowerCase(), s.kind(), url));
                } catch (CredentialCryptoException | IllegalArgumentException e) {
                    log.warn("A stored camera address could not be recovered for camera {} ({})", s.cameraId(), e.getClass().getSimpleName());
                }
            }
        }
        audit.record(new AuditService.Entry(null, null, AuditAction.GATEWAY_CONFIG_FETCHED, "site_gateway", gw.gatewayId().toString(), null,
                Map.of("cameras", out.size()), ip));
        return new Config(gw.gatewayId(), clock.instant().truncatedTo(ChronoUnit.SECONDS).toString(), out);
    }

    // ------------------------------------------------------------------ heartbeat

    public record CameraReport(
            @NotNull UUID cameraId,
            @NotNull @jakarta.validation.constraints.Pattern(regexp = "^(READY|OFFLINE|ERROR|NOT_CONFIGURED)$", message = "Use READY, OFFLINE, ERROR or NOT_CONFIGURED.") String state,
            @Size(max = 2000) String lastError,
            @jakarta.validation.constraints.Pattern(regexp = "^(H264|H265|UNKNOWN)$") String codec,
            @Min(1) @Max(32000) Integer width,
            @Min(1) @Max(32000) Integer height,
            @DecimalMin("0.01") @DecimalMax("999.99") Double fps,
            @Min(1) @Max(10_000_000) Integer bitrateKbps) {}

    public record Heartbeat(
            @Size(max = 40) String agentVersion,
            @Min(0) @Max(100) Integer cpuPercent,
            @Min(0) @Max(100) Integer ramPercent,
            @Min(0) @Max(100) Integer diskPercent,
            @Min(0) @Max(100_000_000) Integer wgHandshakeAgeSeconds,
            @Min(0) @Max(100_000_000) Integer uplinkLatencyMs,
            @Size(max = 200) List<@Valid CameraReport> cameras) {}

    @Transactional
    public void heartbeat(GatewayPrincipal gw, Heartbeat hb) {
        if (!streaming.enabled()) throw ApiException.notFound();
        limiter.check("gateway-heartbeat:" + gw.gatewayId(), 20, Duration.ofMinutes(1));
        Instant now = clock.instant();
        gateways.recordHeartbeat(gw.gatewayId(), new Metrics(clean(hb.agentVersion(), 40), hb.cpuPercent(), hb.ramPercent(), hb.diskPercent(),
                hb.wgHandshakeAgeSeconds(), hb.uplinkLatencyMs()), now);
        if (hb.cameras() == null) return;
        Set<UUID> mine = gateways.cameraIdsOf(gw.gatewayId());
        for (CameraReport r : hb.cameras()) {
            if (!mine.contains(r.cameraId())) continue; // a gateway can only report on its own cameras
            String error = r.lastError() == null ? null : sanitize(r.lastError());
            Probe probe = new Probe(r.cameraId(), r.state(), error, r.codec(), r.width(), r.height(), r.fps(), r.bitrateKbps());
            Optional<Previous> before = health.previous(r.cameraId());
            int failures = "READY".equals(r.state()) ? 0 : before.map(p -> p.consecutiveFailures() + 1).orElse(1);
            health.upsert(probe, failures, now);
            if (before.isEmpty() || !before.get().state().equals(r.state())) {
                health.recordTransition(r.cameraId(), before.map(Previous::state).orElse(null), r.state(), error, now);
            }
        }
    }

    /**
     * Free text from a gateway can contain a camera address (some tools print the failing URL). Any address is removed
     * before it is stored, control characters are dropped and the text is cut to the column size.
     */
    static String sanitize(String text) {
        String t = ADDRESS_IN_TEXT.matcher(text).replaceAll("[address hidden]").replaceAll("[\\p{Cntrl}]", " ").strip();
        if (t.isEmpty()) return null;
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    private static String clean(String s, int max) {
        if (s == null) return null;
        String t = s.replaceAll("[\\p{Cntrl}]", "").strip();
        return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t);
    }

    // ------------------------------------------------------------------ silence detection

    /** Marks gateways that stopped reporting as OFFLINE and their READY cameras with them. Returns the number of gateways. */
    @Transactional
    public int markSilentGatewaysOffline() {
        Instant now = clock.instant();
        List<UUID> stale = gateways.markStaleOffline(now.minus(media.gatewayTimeout()));
        for (UUID id : stale) health.markGatewayCamerasOffline(id, now, "The gateway stopped reporting.");
        return stale.size();
    }

}
