package com.opalzora.liveview.camera.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.support.MediaPropsFixture;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MediaStartupCheckTest {

    private static final String KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private static final StreamingProperties OFF = new StreamingProperties(false, Map.of(), 1);
    private static final StreamingProperties ON = new StreamingProperties(true, Map.of(1, KEY), 1);
    private static final MockEnvironment PROD = new MockEnvironment();
    private static final MockEnvironment TEST = new MockEnvironment().withProperty("spring.profiles.active", "test");

    static {
        TEST.setActiveProfiles("test");
    }

    private static MediaProperties props(String apiUrl, String whep, String hls, String secret, Duration ttl, Duration max, String template) {
        return new MediaProperties(apiUrl, "svc", "pw", whep, hls, secret, List.of(), List.of("10.100.0.0/16"), ttl, max, 4, 10, Duration.ofSeconds(90),
                Duration.ofSeconds(150), template, Duration.ofSeconds(15), Duration.ofSeconds(20), new MediaProperties.Ice(List.of(), List.of(), null, Duration.ofMinutes(10)));
    }

    private static final String SECRET = "s".repeat(40);

    @Test
    void whenStreamingIsOffNothingIsRequired() {
        MediaProperties empty = new MediaProperties(null, null, null, null, null, null, null, null, Duration.ofMinutes(5), Duration.ofMinutes(30), 4, 10,
                Duration.ofSeconds(90), Duration.ofSeconds(150), "rtsp://{tunnelIp}:8554/{path}", Duration.ofSeconds(15), Duration.ofSeconds(20),
                new MediaProperties.Ice(null, null, null, Duration.ofMinutes(10)));
        assertThatCode(() -> new MediaStartupCheck(OFF, empty, PROD)).doesNotThrowAnyException();
    }

    @Test
    void aCompleteConfigurationIsAccepted() {
        MediaProperties ok = props("http://127.0.0.1:9997", "https://s.example.test:8889", "https://s.example.test:8888", SECRET, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}:8554/{path}");
        assertThatCode(() -> new MediaStartupCheck(ON, ok, PROD)).doesNotThrowAnyException();
    }

    @Test
    void eachMissingSettingStopsStartUpAndIsNamedWithoutAnyValue() {
        MediaProperties noApi = props(null, "https://w", "https://h", SECRET, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, noApi, PROD)).hasMessageContaining("api-url");
        MediaProperties noWhep = props("http://a", "", "https://h", SECRET, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, noWhep, PROD)).hasMessageContaining("whep-base-url");
        MediaProperties noHls = props("http://a", "https://w", " ", SECRET, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, noHls, PROD)).hasMessageContaining("hls-base-url");
    }

    @Test
    void theWebhookSecretMustBeLongAndUrlSafe() {
        MediaProperties shortSecret = props("http://a", "https://w", "https://h", "tooshort", Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, shortSecret, PROD)).hasMessageContaining("at least 32").hasMessageNotContaining("tooshort");
        MediaProperties odd = props("http://a", "https://w", "https://h", "s".repeat(39) + "&", Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, odd, PROD)).hasMessageContaining("letters, digits");
        MediaProperties blank = props("http://a", "https://w", "https://h", null, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, blank, PROD)).hasMessageContaining("webhook-secret");
    }

    @Test
    void publicStreamAddressesMustUseHttpsOutsideLocalAndTest() {
        MediaProperties http = props("http://a", "http://w", "https://h", SECRET, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, http, PROD)).hasMessageContaining("https");
        assertThatCode(() -> new MediaStartupCheck(ON, http, TEST)).doesNotThrowAnyException();
    }

    @Test
    void theGatewayNetworksAreRequiredOutsideLocalAndTest() {
        MediaProperties noCidrs = new MediaProperties("http://127.0.0.1:9997", "svc", "pw", "https://s.example.test:8889", "https://s.example.test:8888", SECRET,
                List.of(), List.of(), Duration.ofMinutes(5), Duration.ofMinutes(30), 4, 10, Duration.ofSeconds(90), Duration.ofSeconds(150),
                "rtsp://{tunnelIp}:8554/{path}", Duration.ofSeconds(15), Duration.ofSeconds(20), new MediaProperties.Ice(List.of(), List.of(), null, Duration.ofMinutes(10)));
        assertThatThrownBy(() -> new MediaStartupCheck(ON, noCidrs, PROD)).hasMessageContaining("gateway-allowed-cidrs").hasMessageContaining("LIVEVIEW_GATEWAY_ALLOWED_CIDRS");
        assertThatCode(() -> new MediaStartupCheck(ON, noCidrs, TEST)).as("local harnesses and tests may run without it").doesNotThrowAnyException();
        assertThatCode(() -> new MediaStartupCheck(OFF, noCidrs, PROD)).as("streaming off: nothing is required").doesNotThrowAnyException();
    }

    @Test
    void lifetimesAreBounded() {
        MediaProperties shortTtl = props("http://a", "https://w", "https://h", SECRET, Duration.ofSeconds(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, shortTtl, PROD)).hasMessageContaining("token-ttl");
        MediaProperties longTtl = props("http://a", "https://w", "https://h", SECRET, Duration.ofHours(1), Duration.ofHours(2), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, longTtl, PROD)).hasMessageContaining("token-ttl");
        MediaProperties longSession = props("http://a", "https://w", "https://h", SECRET, Duration.ofMinutes(5), Duration.ofHours(5), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, longSession, PROD)).hasMessageContaining("session-max");
        MediaProperties sessionBelowToken = props("http://a", "https://w", "https://h", SECRET, Duration.ofMinutes(10), Duration.ofMinutes(5), "rtsp://{tunnelIp}/{path}");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, sessionBelowToken, PROD)).hasMessageContaining("session-max");
    }

    @Test
    void theEdgeTemplateMustContainThePathPlaceholder() {
        MediaProperties bad = props("http://a", "https://w", "https://h", SECRET, Duration.ofMinutes(5), Duration.ofMinutes(30), "rtsp://{tunnelIp}:8554/fixed");
        assertThatThrownBy(() -> new MediaStartupCheck(ON, bad, PROD)).hasMessageContaining("{path}");
    }

    @Test
    void thePropertiesNeverPrintTheirSecrets() {
        MediaProperties m = MediaPropsFixture.withIce(List.of(), List.of("turn:t:3478"), "ice-secret-value");
        assertThat(m.toString()).doesNotContain("pw").doesNotContain("ice-secret-value").doesNotContain("w".repeat(40)).contains("redacted");
        assertThat(m.ice().toString()).doesNotContain("ice-secret-value");
    }
}
