package com.opalzora.liveview.support;

import com.opalzora.liveview.camera.media.MediaProperties;
import java.time.Duration;
import java.util.List;

/** TEST ONLY: builds media settings for unit tests without a Spring context. */
public final class MediaPropsFixture {

    private MediaPropsFixture() {}

    public static MediaProperties basic() {
        return of("http://127.0.0.1:9", new MediaProperties.Ice(List.of(), List.of(), null, Duration.ofMinutes(10)));
    }

    public static MediaProperties withApi(String apiUrl) {
        return of(apiUrl, new MediaProperties.Ice(List.of(), List.of(), null, Duration.ofMinutes(10)));
    }

    public static MediaProperties withIce(List<String> stun, List<String> turn, String secret) {
        return of("http://127.0.0.1:9", new MediaProperties.Ice(stun, turn, secret, Duration.ofMinutes(10)));
    }

    public static MediaProperties of(String apiUrl, MediaProperties.Ice ice) {
        return new MediaProperties(apiUrl, "svc", "pw", "https://stream.example.test:8889", "https://stream.example.test:8888",
                "w".repeat(40), List.of("127.0.0.1"), List.of(), Duration.ofMinutes(5), Duration.ofMinutes(30), 4, 10,
                Duration.ofSeconds(90), Duration.ofSeconds(150), "rtsp://{tunnelIp}:8554/{path}", Duration.ofSeconds(15), Duration.ofSeconds(20), ice);
    }

    /** Same settings with different values for the fields a test needs to vary. */
    public static MediaProperties custom(String whep, String hls, String secret, Duration tokenTtl, Duration sessionMax, String template) {
        return new MediaProperties("http://127.0.0.1:9", "svc", "pw", whep, hls, secret, List.of("127.0.0.1"), List.of(), tokenTtl, sessionMax, 4, 10,
                Duration.ofSeconds(90), Duration.ofSeconds(150), template, Duration.ofSeconds(15), Duration.ofSeconds(20),
                new MediaProperties.Ice(List.of(), List.of(), null, Duration.ofMinutes(10)));
    }
}
