package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.camera.StreamKind;
import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.AdminCamera;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.CameraRequest;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.GatewayRef;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Page;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Settings;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.Setup;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SourceInfo;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SourceResult;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.TestCheck;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.TestResult;
import com.opalzora.liveview.camera.admin.CameraAdminRepository.GatewayState;
import com.opalzora.liveview.camera.admin.CameraAdminRepository.SiteState;
import com.opalzora.liveview.camera.crypto.CameraCredentialCipher;
import com.opalzora.liveview.camera.crypto.CameraKeyring;
import com.opalzora.liveview.camera.media.PathSyncService;
import com.opalzora.liveview.camera.stream.StreamRevocationService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.ErrorCode;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.RateLimiter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin management of cameras: record, edit, assign to a project, enable or disable, store sealed stream sources.
 * Phase B never opens a stored source and never contacts a camera, a gateway or a media server.
 *
 * <p>Rule that holds after every change: an enabled camera that is not a test source has a usable gateway of its own
 * site and every stream it needs. Changes that would break it are refused, and moving a camera to another project (or
 * revoking its gateway) disables it.
 */
@Service
public class CameraAdminService {

    static final int MAX_POSITION = 99;

    private static final int WRITES = 120;
    private static final int CREDENTIAL_WRITES = 30;
    private static final int TESTS = 30;
    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final CameraAdminRepository repo;
    private final CameraCredentialCipher cipher;
    private final CameraKeyring keyring;
    private final StreamingProperties streaming;
    private final AuditService audit;
    private final RateLimiter limiter;
    private final StreamRevocationService revocation;
    private final PathSyncService paths;

    public CameraAdminService(CameraAdminRepository repo, CameraCredentialCipher cipher, CameraKeyring keyring,
                              StreamingProperties streaming, AuditService audit, RateLimiter limiter,
                              StreamRevocationService revocation, PathSyncService paths) {
        this.repo = repo;
        this.cipher = cipher;
        this.keyring = keyring;
        this.streaming = streaming;
        this.audit = audit;
        this.limiter = limiter;
        this.revocation = revocation;
        this.paths = paths;
    }

    // ------------------------------------------------------------------ reads

    public Settings settings() {
        return new Settings(streaming.enabled(), keyring.hasActiveKey());
    }

    public Page list(UUID projectId, UUID siteId, Boolean active, String q, int page, int size) {
        String query = q == null || q.isBlank() ? null : q.strip();
        return new Page(repo.list(projectId, siteId, active, query, size, page * size), repo.count(projectId, siteId, active, query), page, size);
    }

    public AdminCamera get(UUID id) {
        return repo.find(id).orElseThrow(ApiException::notFound);
    }

    // ------------------------------------------------------------------ camera writes

    /** Creates a disabled camera. */
    @Transactional
    public AdminCamera create(UUID projectId, CameraRequest r, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES, WINDOW);
        if (!repo.projectExists(projectId)) throw ApiException.notFound();
        boolean mainEnabled = Boolean.TRUE.equals(r.mainEnabled());
        boolean testSource = Boolean.TRUE.equals(r.testSource());
        int position = r.position() == null ? repo.nextPosition(projectId) : r.position();
        Map<String, String> errors = new LinkedHashMap<>();
        if (r.position() == null && position > MAX_POSITION) errors.put("position", "A project can have at most " + MAX_POSITION + " cameras.");
        checkProjectFields(projectId, r, position, null, errors);
        checkRelations(r, null, errors);
        if (!errors.isEmpty()) throw ApiException.validation(errors);
        UUID id = repo.insert(projectId, r, position, mainEnabled, testSource);
        Map<String, Object> details = new LinkedHashMap<>();
        if (r.siteId() != null) details.put("siteId", r.siteId().toString());
        if (r.gatewayId() != null) details.put("gatewayId", r.gatewayId().toString());
        details.put("testSource", testSource);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_CREATED, "camera", id.toString(), projectId, details, ip));
        return get(id);
    }

    @Transactional
    public AdminCamera update(UUID id, CameraRequest r, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES, WINDOW);
        AdminCamera before = get(id);
        boolean mainEnabled = r.mainEnabled() == null ? before.mainEnabled() : r.mainEnabled();
        boolean testSource = r.testSource() == null ? before.testSource() : r.testSource();
        int position = r.position() == null ? before.position() : r.position();
        Map<String, String> errors = new LinkedHashMap<>();
        checkProjectFields(before.projectId(), r, position, id, errors);
        checkRelations(r, before, errors);
        if (!errors.isEmpty()) throw ApiException.validation(errors);

        if (before.active()) {
            GatewayRef gateway = r.gatewayId() == null ? null : gatewayRef(r.gatewayId());
            Setup after = AdminCameraDtos.setupOf(testSource, gateway, before.subSource().configured(), mainEnabled, before.mainSource().configured());
            if (!after.complete()) throw incomplete("This camera is enabled. Disable it before making this change", after);
        }
        repo.update(id, r, position, mainEnabled, testSource);
        boolean repointed = !Objects.equals(before.site() == null ? null : before.site().id(), r.siteId())
                || !Objects.equals(before.gateway() == null ? null : before.gateway().id(), r.gatewayId());
        if (repointed) revocation.revokeCamera(id, "CAMERA_RECONFIGURED");
        paths.syncAfterCommit(id);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_UPDATED, "camera", id.toString(), before.projectId(),
                Map.of("changed", changedFields(before, r, position, mainEnabled, testSource)), ip));
        return get(id);
    }

    @Transactional
    public AdminCamera setStatus(UUID id, boolean active, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES, WINDOW);
        AdminCamera before = get(id);
        if (before.active() == active) return before;
        if (active && !before.setup().complete()) throw incomplete("This camera is not ready to be enabled", before.setup());
        repo.setActive(id, active);
        if (!active) revocation.revokeCamera(id, "CAMERA_DISABLED");
        paths.syncAfterCommit(id);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), active ? AuditAction.CAMERA_ENABLED : AuditAction.CAMERA_DISABLED,
                "camera", id.toString(), before.projectId(), Map.of(), ip));
        return get(id);
    }

    /** Moves the camera to another project (last position there). It is disabled, so the new customer sees nothing until an admin enables it. */
    @Transactional
    public AdminCamera moveToProject(UUID id, UUID projectId, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-write:" + admin.id(), WRITES, WINDOW);
        AdminCamera before = get(id);
        if (before.projectId().equals(projectId)) return before;
        if (!repo.projectExists(projectId)) throw ApiException.validation("projectId", "Choose an existing project.");
        if (repo.identifierTaken(projectId, before.identifier(), null)) {
            throw ApiException.validation("projectId", "That project already has a camera with the identifier " + before.identifier() + ".");
        }
        int position = repo.nextPosition(projectId);
        if (position > MAX_POSITION) throw ApiException.validation("projectId", "That project already has " + MAX_POSITION + " cameras.");
        repo.moveToProject(id, projectId, position);
        boolean disabled = before.active();
        if (disabled) repo.setActive(id, false);
        revocation.revokeCamera(id, "CAMERA_MOVED");
        paths.syncAfterCommit(id);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_ASSIGNED, "camera", id.toString(), projectId,
                Map.of("fromProjectId", before.projectId().toString(), "toProjectId", projectId.toString(), "disabled", disabled), ip));
        return get(id);
    }

    // ------------------------------------------------------------------ credentials (write-only)

    /** Seals the address and stores it. Neither the address nor the ciphertext is returned, logged or audited. */
    @Transactional
    public SourceResult setSource(UUID cameraId, StreamKind kind, String rtspUrl, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-credentials:" + admin.id(), CREDENTIAL_WRITES, WINDOW);
        AdminCamera camera = get(cameraId);
        if (!keyring.hasActiveKey()) {
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE, "Camera credential storage is not configured on the server.", null, null);
        }
        if (kind == StreamKind.MAIN && !camera.mainEnabled()) {
            throw ApiException.conflict("kind", "Turn on the main stream for this camera before storing its address.");
        }
        String problem = RtspSourceValidator.problem(rtspUrl);
        if (problem != null) throw ApiException.validation("rtspUrl", problem);
        repo.upsertSource(cameraId, kind, cipher.seal(cameraId, kind, rtspUrl), admin.id());
        paths.syncAfterCommit(cameraId);
        SourceInfo info = repo.sourceInfo(cameraId, kind);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_CREDENTIALS_SET, "camera", cameraId.toString(),
                camera.projectId(), Map.of("kind", kind.name(), "action", "set", "keyVersion", info.keyVersion()), ip));
        return new SourceResult(kind.name(), true, info.keyVersion(), info.updatedAt());
    }

    @Transactional
    public SourceResult removeSource(UUID cameraId, StreamKind kind, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-credentials:" + admin.id(), CREDENTIAL_WRITES, WINDOW);
        AdminCamera camera = get(cameraId);
        SourceInfo current = kind == StreamKind.MAIN ? camera.mainSource() : camera.subSource();
        if (!current.configured()) return new SourceResult(kind.name(), false, null, null);
        if (camera.active() && !camera.testSource() && (kind == StreamKind.SUB || camera.mainEnabled())) {
            throw ApiException.conflict("kind", "This camera is enabled and needs this stream. Disable the camera first.");
        }
        repo.deleteSource(cameraId, kind);
        paths.syncAfterCommit(cameraId);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_CREDENTIALS_SET, "camera", cameraId.toString(),
                camera.projectId(), Map.of("kind", kind.name(), "action", "removed"), ip));
        return new SourceResult(kind.name(), false, null, null);
    }

    // ------------------------------------------------------------------ configuration check

    /** Checks the stored configuration only. No camera, gateway or media server is contacted and no stored source is opened. */
    public TestResult test(UUID cameraId, LiveViewPrincipal admin, String ip) {
        limiter.check("admin-camera-test:" + admin.id(), TESTS, WINDOW);
        AdminCamera c = get(cameraId);
        List<TestCheck> checks = new ArrayList<>();
        checks.add(new TestCheck("CREDENTIAL_STORAGE", keyring.hasActiveKey(),
                keyring.hasActiveKey() ? "Credential storage is configured." : "Credential storage is not configured on the server."));
        if (c.testSource()) {
            checks.add(new TestCheck("TEST_SOURCE", true, "This is a test source: no gateway or stream address is needed."));
        } else {
            boolean gatewayOk = c.gateway() != null && !"REVOKED".equals(c.gateway().status());
            checks.add(new TestCheck("GATEWAY", gatewayOk, c.gateway() == null ? "No gateway is assigned."
                    : gatewayOk ? "A gateway is assigned." : "The assigned gateway has been revoked."));
            checks.add(new TestCheck("SUB_SOURCE", c.subSource().configured(),
                    c.subSource().configured() ? "The sub stream address is stored." : "The sub stream address is not set."));
            if (c.mainEnabled()) {
                checks.add(new TestCheck("MAIN_SOURCE", c.mainSource().configured(),
                        c.mainSource().configured() ? "The main stream address is stored." : "The main stream address is not set."));
            }
        }
        boolean ready = checks.stream().allMatch(TestCheck::ok);
        audit.record(new AuditService.Entry(admin.id(), admin.role(), AuditAction.CAMERA_TESTED, "camera", cameraId.toString(), c.projectId(),
                Map.of("mode", "CONFIGURATION_ONLY", "ready", ready), ip));
        return new TestResult("CONFIGURATION_ONLY", ready, List.copyOf(checks), "NOT_AVAILABLE_YET");
    }

    // ------------------------------------------------------------------ rules

    private void checkProjectFields(UUID projectId, CameraRequest r, int position, UUID exceptId, Map<String, String> errors) {
        if (repo.identifierTaken(projectId, r.identifier(), exceptId)) errors.put("identifier", "This project already has a camera with this identifier.");
        if (position > MAX_POSITION) errors.putIfAbsent("position", "Use 1 to " + MAX_POSITION + ".");
        else if (repo.positionTaken(projectId, position, exceptId)) errors.put("position", "Another camera in this project already uses this position.");
    }

    /** Site and gateway must exist, belong together, and not be unusable. Unchanged links are not re-checked for inactivity. */
    private void checkRelations(CameraRequest r, AdminCamera before, Map<String, String> errors) {
        UUID siteId = r.siteId();
        UUID gatewayId = r.gatewayId();
        if (siteId == null) {
            if (gatewayId != null) errors.put("gatewayId", "Choose a site before choosing a gateway.");
            return;
        }
        SiteState site = repo.siteState(siteId).orElse(null);
        if (site == null) {
            errors.put("siteId", "Choose an existing site.");
            return;
        }
        boolean siteUnchanged = before != null && before.site() != null && before.site().id().equals(siteId);
        if (!site.active() && !siteUnchanged) errors.put("siteId", "This site is inactive. Choose an active site.");
        if (gatewayId == null) return;
        GatewayState gateway = repo.gatewayState(gatewayId).orElse(null);
        if (gateway == null) {
            errors.put("gatewayId", "Choose an existing gateway.");
        } else if (!gateway.siteId().equals(siteId)) {
            errors.put("gatewayId", "This gateway belongs to a different site.");
        } else if ("REVOKED".equals(gateway.status())) {
            errors.put("gatewayId", "This gateway has been revoked. Choose another.");
        }
    }

    private GatewayRef gatewayRef(UUID gatewayId) {
        GatewayState state = repo.gatewayState(gatewayId).orElseThrow(ApiException::notFound);
        return new GatewayRef(gatewayId, null, state.status());
    }

    private static ApiException incomplete(String lead, Setup setup) {
        List<String> parts = new ArrayList<>();
        for (String m : setup.missing()) {
            parts.add(switch (m) {
                case "GATEWAY" -> "a usable gateway of the camera's site";
                case "SUB_SOURCE" -> "the sub stream address";
                case "MAIN_SOURCE" -> "the main stream address";
                default -> m;
            });
        }
        return ApiException.conflict("setup", lead + ": it needs " + String.join(", ", parts) + ".");
    }

    private static List<String> changedFields(AdminCamera b, CameraRequest r, int position, boolean mainEnabled, boolean testSource) {
        List<String> changed = new ArrayList<>();
        if (!b.name().equals(r.name())) changed.add("name");
        if (!b.identifier().equals(r.identifier())) changed.add("identifier");
        if (b.position() != position) changed.add("position");
        if (!Objects.equals(b.site() == null ? null : b.site().id(), r.siteId())) changed.add("site");
        if (!Objects.equals(b.gateway() == null ? null : b.gateway().id(), r.gatewayId())) changed.add("gateway");
        if (!Objects.equals(b.brand(), r.brand())) changed.add("brand");
        if (!Objects.equals(b.model(), r.model())) changed.add("model");
        if (!b.codec().equals(r.codec() == null ? "UNKNOWN" : r.codec())) changed.add("codec");
        if (b.mainEnabled() != mainEnabled) changed.add("mainEnabled");
        if (b.testSource() != testSource) changed.add("testSource");
        return changed;
    }
}
