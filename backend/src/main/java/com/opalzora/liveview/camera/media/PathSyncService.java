package com.opalzora.liveview.camera.media;

import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.media.MediaMtxClient.PathConf;
import com.opalzora.liveview.camera.stream.AfterCommit;
import com.opalzora.liveview.camera.stream.CameraStreamRepository;
import com.opalzora.liveview.camera.stream.CameraStreamRepository.CameraFacts;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Keeps the central media server's paths in step with the cameras. Each enabled, set-up camera has a path
 * {@code <slug>-sub} (and {@code <slug>-main} when its main stream is on) whose source is the gateway's relay
 * ({@code rtsp://<tunnel ip>:8554/<path>}, with <b>no credentials</b>): the camera address itself stays on the gateway.
 * Paths are on demand, so nothing flows over the site's uplink while nobody is watching.
 *
 * <p>Only paths whose name has this application's shape are ever changed or deleted. All calls are best effort and
 * repeatable: a failure is logged without detail and the next reconcile repairs it.
 */
@Service
public class PathSyncService {

    private static final Logger log = LoggerFactory.getLogger(PathSyncService.class);
    private static final Pattern OURS = Pattern.compile("^[a-z0-9]{32}-(sub|main)$");

    private final StreamingProperties streaming;
    private final MediaProperties media;
    private final MediaMtxClient client;
    private final CameraStreamRepository cameras;

    public PathSyncService(StreamingProperties streaming, MediaProperties media, MediaMtxClient client, CameraStreamRepository cameras) {
        this.streaming = streaming;
        this.media = media;
        this.client = client;
        this.cameras = cameras;
    }

    /** Brings one camera's paths up to date after the current transaction commits. */
    public void syncAfterCommit(UUID cameraId) {
        if (!streaming.enabled()) return;
        AfterCommit.run(() -> syncCamera(cameraId));
    }

    public void syncGatewayAfterCommit(UUID gatewayId) {
        if (!streaming.enabled()) return;
        AfterCommit.run(() -> {
            try {
                for (CameraFacts f : cameras.allOfGateway(gatewayId)) apply(f);
            } catch (RuntimeException e) {
                log.warn("Media path sync for a gateway failed ({})", e.getClass().getSimpleName());
            }
        });
    }

    public void syncCamera(UUID cameraId) {
        if (!streaming.enabled()) return;
        try {
            cameras.findById(cameraId).ifPresent(this::apply);
        } catch (RuntimeException e) {
            log.warn("Media path sync for a camera failed ({})", e.getClass().getSimpleName());
        }
    }

    /** Makes the media server match the database: adds missing paths, fixes changed sources, removes stale ones. */
    public int reconcile() {
        if (!streaming.enabled()) return 0;
        try {
            Map<String, String> desired = new LinkedHashMap<>();
            for (CameraFacts f : cameras.allEnabled()) desired.putAll(desiredPaths(f));
            Map<String, String> existing = new HashMap<>();
            for (PathConf p : client.listPaths()) if (OURS.matcher(p.name()).matches()) existing.put(p.name(), p.source());

            int changes = 0;
            for (String name : existing.keySet()) {
                if (!desired.containsKey(name)) {
                    client.deletePath(name);
                    changes++;
                }
            }
            for (Map.Entry<String, String> d : desired.entrySet()) {
                if (!d.getValue().equals(existing.get(d.getKey()))) {
                    client.upsertPath(d.getKey(), conf(d.getValue()));
                    changes++;
                }
            }
            return changes;
        } catch (RuntimeException e) {
            log.warn("Media path reconcile failed ({})", e.getClass().getSimpleName());
            return -1;
        }
    }

    /** Desired path to source for one camera: empty unless it is enabled, has a usable gateway and a stored sub stream. */
    public Map<String, String> desiredPaths(CameraFacts f) {
        Map<String, String> out = new LinkedHashMap<>();
        boolean usable = f.active() && f.gatewayId() != null && !"REVOKED".equals(f.gatewayStatus()) && f.tunnelIp() != null && f.subSet();
        if (!usable) return out;
        out.put(f.gatewayPath() + "-sub", source(f.tunnelIp(), f.gatewayPath() + "-sub"));
        if (f.mainEnabled() && f.mainSet()) out.put(f.gatewayPath() + "-main", source(f.tunnelIp(), f.gatewayPath() + "-main"));
        return out;
    }

    private void apply(CameraFacts f) {
        Map<String, String> desired = desiredPaths(f);
        for (String kind : List.of("sub", "main")) {
            String path = f.gatewayPath() + "-" + kind;
            String src = desired.get(path);
            if (src != null) client.upsertPath(path, conf(src));
            else client.deletePath(path);
        }
    }

    private String source(String tunnelIp, String path) {
        return media.edgeSourceTemplate().replace("{tunnelIp}", tunnelIp).replace("{path}", path);
    }

    private Map<String, Object> conf(String source) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("source", source);
        c.put("sourceOnDemand", true);
        c.put("sourceOnDemandStartTimeout", media.sourceOnDemandStartTimeout().toSeconds() + "s");
        c.put("sourceOnDemandCloseAfter", media.sourceOnDemandCloseAfter().toSeconds() + "s");
        c.put("rtspTransport", "tcp");
        return c;
    }
}
