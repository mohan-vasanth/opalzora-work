package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.camera.media.IpAllowList;
import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.camera.stream.MediaAuthService.Decision;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The webhook MediaMTX calls to authenticate a viewer ({@code authMethod: http}). It is a machine endpoint: no cookie,
 * no CSRF token, and it must never be reachable through the public proxy. Three independent checks protect it: the
 * feature switch, the caller's address (allow-list, default this machine only) and a secret (query parameter, so it never
 * appears in the request path that error handling logs). Every failure is a 401, which MediaMTX treats as "refused".
 *
 * <p>An allow answers 200 with {@code {"expireAt": "<RFC 3339>"}}; MediaMTX allows a 2xx with an unreadable body without
 * any expiry, so a 2xx is only ever produced from a typed map that always serialises to valid JSON.
 */
@RestController
public class MediaAuthController {

    private final StreamingProperties streaming;
    private final MediaProperties media;
    private final MediaAuthService service;
    private final IpAllowList callers;

    public MediaAuthController(StreamingProperties streaming, MediaProperties media, MediaAuthService service) {
        this.streaming = streaming;
        this.media = media;
        this.service = service;
        this.callers = new IpAllowList(media.webhookAllowedIpsOrLoopback());
    }

    @PostMapping(value = "/internal/mediamtx/auth", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> auth(@RequestParam(name = "secret", required = false) String secret,
                                                    @RequestBody MediaAuthService.Request body, HttpServletRequest req) {
        if (!streaming.enabled()) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "not found"));
        if (!callers.matches(req.getRemoteAddr()) || !secretOk(secret)) return denied();
        Decision d = service.authorize(body);
        if (!d.allowed()) return denied();
        Map<String, Object> out = new LinkedHashMap<>();
        if (d.expireAt() != null) out.put("expireAt", d.expireAt().toString());
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(out);
    }

    private boolean secretOk(String presented) {
        if (presented == null || media.blank(media.webhookSecret())) return false;
        return MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), media.webhookSecret().getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity<Map<String, Object>> denied() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", "denied"));
    }
}
