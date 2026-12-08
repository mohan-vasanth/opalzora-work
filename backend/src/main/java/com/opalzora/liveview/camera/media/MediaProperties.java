package com.opalzora.liveview.camera.media;

import jakarta.validation.constraints.Min;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the central media server (MediaMTX) integration. Only used when {@code liveview.streaming.enabled} is
 * true; every value comes from the environment and none of the secrets is ever logged or sent to a browser.
 *
 * @param apiUrl              central MediaMTX Control API, reachable only from the backend (loopback or the private tunnel)
 * @param apiUser             service account MediaMTX presents to the webhook for API calls
 * @param whepBaseUrl         public base URL of the WebRTC (WHEP) server, e.g. https://stream.example.com:8889
 * @param hlsBaseUrl          public base URL of the HLS server
 * @param webhookSecret       secret path segment of the MediaMTX authentication webhook
 * @param webhookAllowedIps   addresses or CIDR ranges allowed to call the webhook (default: this machine only)
 * @param gatewayAllowedCidrs optional allow-list for the gateway-facing API (empty = token only)
 * @param tokenTtl            how long a stream token can be used to START a session
 * @param sessionMax          longest a media session may last (also capped by the end of the viewing hours)
 * @param edgeSourceTemplate  how the central server reaches a gateway's relay; {tunnelIp} and {path} are replaced
 */
@Validated
@ConfigurationProperties(prefix = "liveview.streaming.media")
public record MediaProperties(
        String apiUrl,
        String apiUser,
        String apiPassword,
        String whepBaseUrl,
        String hlsBaseUrl,
        String webhookSecret,
        List<String> webhookAllowedIps,
        List<String> gatewayAllowedCidrs,
        @DefaultValue("5m") Duration tokenTtl,
        @DefaultValue("30m") Duration sessionMax,
        @DefaultValue("4") @Min(1) int maxSessionsPerUser,
        @DefaultValue("10") @Min(1) int maxSessionsPerCamera,
        @DefaultValue("90s") Duration gatewayTimeout,
        @DefaultValue("150s") Duration healthTimeout,
        @DefaultValue("rtsp://{tunnelIp}:8554/{path}") String edgeSourceTemplate,
        @DefaultValue("15s") Duration sourceOnDemandStartTimeout,
        @DefaultValue("20s") Duration sourceOnDemandCloseAfter,
        @DefaultValue Ice ice) {

    /** @param turnSecret shared secret of the TURN server (coturn "use-auth-secret"); blank = no TURN relay offered */
    public record Ice(List<String> stunUrls, List<String> turnUrls, String turnSecret, @DefaultValue("10m") Duration turnTtl) {
        public List<String> stunUrlsOrEmpty() {
            return clean(stunUrls);
        }

        public List<String> turnUrlsOrEmpty() {
            return clean(turnUrls);
        }

        public boolean turnConfigured() {
            return !turnUrlsOrEmpty().isEmpty() && turnSecret != null && !turnSecret.isBlank();
        }

        @Override
        public String toString() {
            return "Ice[stun=" + stunUrlsOrEmpty().size() + ", turn=" + turnUrlsOrEmpty().size() + ", turnSecret=<redacted>]";
        }
    }

    public List<String> webhookAllowedIpsOrLoopback() {
        List<String> list = clean(webhookAllowedIps);
        return list.isEmpty() ? List.of("127.0.0.1", "::1") : list;
    }

    public List<String> gatewayAllowedCidrsOrEmpty() {
        return clean(gatewayAllowedCidrs);
    }

    public boolean blank(String v) {
        return v == null || v.isBlank();
    }

    /** URL without a trailing slash. */
    public static String trimSlash(String url) {
        if (url == null) return "";
        String u = url.strip();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static List<String> clean(List<String> in) {
        return in == null ? List.of() : in.stream().filter(s -> s != null && !s.isBlank()).map(String::strip).toList();
    }

    /** Never prints credentials or secrets. */
    @Override
    public String toString() {
        return "MediaProperties[apiUrl=" + apiUrl + ", whepBaseUrl=" + whepBaseUrl + ", hlsBaseUrl=" + hlsBaseUrl
                + ", tokenTtl=" + tokenTtl + ", sessionMax=" + sessionMax + ", credentials=<redacted>]";
    }
}
