package com.opalzora.liveview.camera.media;

import com.opalzora.liveview.camera.StreamingProperties;
import java.time.Duration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * When streaming is switched on, the media-server settings must be complete and safe, or the application refuses to
 * start. When streaming is off (the default) nothing here is required. Messages name the setting, never its value.
 */
@Component
public class MediaStartupCheck {

    public MediaStartupCheck(StreamingProperties streaming, MediaProperties m, Environment env) {
        if (!streaming.enabled()) return;
        boolean localOrTest = env.acceptsProfiles(Profiles.of("local", "test"));
        require(!m.blank(m.apiUrl()), "api-url");
        require(!m.blank(m.apiUser()), "api-user");
        require(!m.blank(m.apiPassword()), "api-password");
        require(!m.blank(m.whepBaseUrl()), "whep-base-url");
        require(!m.blank(m.hlsBaseUrl()), "hls-base-url");
        if (m.blank(m.webhookSecret()) || m.webhookSecret().length() < 32) {
            throw new IllegalStateException("liveview.streaming.media.webhook-secret must be at least 32 characters when streaming is enabled");
        }
        if (!m.webhookSecret().matches("[A-Za-z0-9_-]+")) {
            throw new IllegalStateException("liveview.streaming.media.webhook-secret may only contain letters, digits, '-' and '_'");
        }
        if (!localOrTest && !(m.whepBaseUrl().startsWith("https://") && m.hlsBaseUrl().startsWith("https://"))) {
            throw new IllegalStateException("liveview.streaming.media.whep-base-url and hls-base-url must use https outside local/test");
        }
        if (!localOrTest && m.gatewayAllowedCidrsOrEmpty().isEmpty()) {
            throw new IllegalStateException("liveview.streaming.media.gateway-allowed-cidrs (LIVEVIEW_GATEWAY_ALLOWED_CIDRS) is required when streaming is enabled outside local/test");
        }
        if (m.tokenTtl().compareTo(Duration.ofSeconds(30)) < 0 || m.tokenTtl().compareTo(Duration.ofMinutes(15)) > 0) {
            throw new IllegalStateException("liveview.streaming.media.token-ttl must be between 30 seconds and 15 minutes");
        }
        if (m.sessionMax().compareTo(m.tokenTtl()) < 0 || m.sessionMax().compareTo(Duration.ofHours(4)) > 0) {
            throw new IllegalStateException("liveview.streaming.media.session-max must be between token-ttl and 4 hours");
        }
        if (!m.edgeSourceTemplate().contains("{path}")) {
            throw new IllegalStateException("liveview.streaming.media.edge-source-template must contain {path}");
        }
    }

    private static void require(boolean ok, String name) {
        if (!ok) throw new IllegalStateException("liveview.streaming.media." + name + " is required when streaming is enabled");
    }
}
