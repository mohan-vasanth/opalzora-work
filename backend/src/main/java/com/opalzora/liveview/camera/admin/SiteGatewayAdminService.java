package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.media.PathSyncService;
import com.opalzora.liveview.camera.stream.CameraStreamRepository;
import com.opalzora.liveview.camera.stream.StreamRevocationService;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Gateway;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.GatewayRequest;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Site;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SiteRequest;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sites and their gateways. Registration records the gateway; the agent, token and tunnel come in a later phase. */
@Service
public class SiteGatewayAdminService {

    static final int WRITES_PER_WINDOW = 120;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private static final Pattern IPV4 = Pattern.compile("^(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})$");
    private static final Pattern WG_KEY = Pattern.compile("^[A-Za-z0-9+/]{43}=$");

    private final SiteRepository sites;
    private final GatewayRepository gateways;
    private final CameraAdminRepository cameras;
    private final AuditService audit;
    private final RateLimiter limiter;
    private final StreamRevocationService revocation;
    private final PathSyncService paths;
    private final CameraStreamRepository cameraFacts;

    public SiteGatewayAdminService(SiteRepository sites, GatewayRepository gateways, CameraAdminRepository cameras,
                                   AuditService audit, RateLimiter limiter, StreamRevocationService revocation, PathSyncService paths,
                                   CameraStreamRepository cameraFacts) {
        this.sites = sites;
        this.gateways = gateways;
        this.cameras = cameras;
        this.audit = audit;
        this.limiter = limiter;
        this.revocation = revocation;
        this.paths = paths;
        this.cameraFacts = cameraFacts;
    }

    // ------------------------------------------------------------------ sites

    public List<Site> listSites() {
        return sites.list();
    }

    public Site getSite(UUID id) {
        return sites.find(id).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Site createSite(SiteRequest r, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES_PER_WINDOW, WINDOW);
        if (sites.nameTaken(r.name(), null)) throw ApiException.conflict("name", "A site with this name already exists.");
        UUID id = sites.insert(r, r.active() == null || r.active(), admin.id());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.SITE_CREATED, "camera_site", id.toString(), null,
                Map.of("connectionType", r.connectionType()), ip));
        return getSite(id);
    }

    @Transactional
    public Site updateSite(UUID id, SiteRequest r, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES_PER_WINDOW, WINDOW);
        Site before = getSite(id);
        if (sites.nameTaken(r.name(), id)) throw ApiException.conflict("name", "A site with this name already exists.");
        boolean active = r.active() == null ? before.active() : r.active();
        sites.update(id, r, active);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.SITE_UPDATED, "camera_site", id.toString(), null,
                Map.of("active", active, "connectionType", r.connectionType()), ip));
        return getSite(id);
    }

    // ------------------------------------------------------------------ gateways

    public List<Gateway> listGateways(UUID siteId) {
        if (siteId != null) getSite(siteId);
        return gateways.list(siteId);
    }

    public Gateway getGateway(UUID id) {
        return gateways.find(id).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Gateway registerGateway(UUID siteId, GatewayRequest r, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES_PER_WINDOW, WINDOW);
        Site site = getSite(siteId);
        if (!site.active()) throw ApiException.conflict("siteId", "This site is inactive. Activate it before adding a gateway.");
        validate(r, siteId, null);
        UUID id = gateways.insert(siteId, r.name(), r.tunnelIp(), r.wgPublicKey());
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.GATEWAY_REGISTERED, "site_gateway", id.toString(), null,
                Map.of("siteId", siteId.toString(), "hasWireGuardKey", r.wgPublicKey() != null), ip));
        return getGateway(id);
    }

    @Transactional
    public Gateway updateGateway(UUID id, GatewayRequest r, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES_PER_WINDOW, WINDOW);
        Gateway before = getGateway(id);
        if ("REVOKED".equals(before.status())) throw ApiException.conflict(null, "A revoked gateway cannot be changed.");
        validate(r, before.siteId(), id);
        gateways.update(id, r.name(), r.tunnelIp(), r.wgPublicKey());
        paths.syncGatewayAfterCommit(id); // the relay address of its cameras may have changed
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.GATEWAY_UPDATED, "site_gateway", id.toString(), null,
                Map.of("siteId", before.siteId().toString(), "hasWireGuardKey", r.wgPublicKey() != null), ip));
        return getGateway(id);
    }

    /**
     * Permanently stops a gateway from being used. Cameras that depend on it are disabled in the same transaction so an
     * enabled camera always has a usable gateway.
     */
    @Transactional
    public Gateway revokeGateway(UUID id, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES_PER_WINDOW, WINDOW);
        Gateway before = getGateway(id);
        if ("REVOKED".equals(before.status())) return before;
        gateways.revoke(id);
        List<UUID> disabled = cameras.disableCamerasOfGateway(id);
        // every camera of the gateway (enabled or not) loses its live views and its media paths
        for (var f : cameraFacts.allOfGateway(id)) revocation.revokeCamera(f.id(), "GATEWAY_REVOKED");
        paths.syncGatewayAfterCommit(id);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.GATEWAY_REVOKED, "site_gateway", id.toString(), null,
                Map.of("siteId", before.siteId().toString(), "camerasDisabled", disabled.size()), ip));
        for (UUID cameraId : disabled) {
            audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_DISABLED, "camera", cameraId.toString(), null,
                    Map.of("reason", "GATEWAY_REVOKED"), ip));
        }
        return getGateway(id);
    }

    // ------------------------------------------------------------------ rules

    private void validate(GatewayRequest r, UUID siteId, UUID exceptId) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (gateways.nameTaken(siteId, r.name(), exceptId)) errors.put("name", "This site already has a gateway with this name.");
        String ipProblem = tunnelIpProblem(r.tunnelIp());
        if (ipProblem != null) errors.put("tunnelIp", ipProblem);
        else if (gateways.tunnelIpTaken(r.tunnelIp(), exceptId)) errors.put("tunnelIp", "Another gateway already uses this tunnel address.");
        if (r.wgPublicKey() != null) {
            if (!WG_KEY.matcher(r.wgPublicKey()).matches()) errors.put("wgPublicKey", "A WireGuard public key is 44 characters of base64 ending with =.");
            else if (gateways.wgKeyTaken(r.wgPublicKey(), exceptId)) errors.put("wgPublicKey", "Another gateway already uses this key.");
        }
        if (!errors.isEmpty()) throw ApiException.validation(errors);
    }

    /** The tunnel address is a private (RFC 1918) IPv4 address in plain dotted form. */
    static String tunnelIpProblem(String ip) {
        if (ip == null || ip.isBlank()) return "Enter the tunnel address.";
        Matcher m = IPV4.matcher(ip);
        if (!m.matches()) return "Enter an IPv4 address such as 10.8.0.11.";
        int[] p = new int[4];
        for (int i = 0; i < 4; i++) {
            p[i] = Integer.parseInt(m.group(i + 1));
            if (p[i] > 255) return "Enter an IPv4 address such as 10.8.0.11.";
        }
        boolean priv = p[0] == 10 || (p[0] == 172 && p[1] >= 16 && p[1] <= 31) || (p[0] == 192 && p[1] == 168);
        return priv ? null : "Use a private address (10.x.x.x, 172.16-31.x.x or 192.168.x.x).";
    }
}
