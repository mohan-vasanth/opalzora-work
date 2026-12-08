package com.opalzora.liveview.camera.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.camera.media.MediaMtxClient.PathConf;
import com.opalzora.liveview.support.FakeMediaMtx;
import com.opalzora.liveview.support.MediaPropsFixture;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MediaMtxClientTest {

    private static final FakeMediaMtx MEDIA = new FakeMediaMtx();
    private final MediaMtxClient client = new MediaMtxClient(MediaPropsFixture.withApi(MEDIA.baseUrl()));
    private static final String PATH = "a".repeat(32) + "-sub";

    @BeforeEach
    void reset() {
        MEDIA.reset();
    }

    @AfterAll
    static void stop() {
        MEDIA.close();
    }

    private static Map<String, Object> conf(String source) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("source", source);
        c.put("sourceOnDemand", true);
        c.put("sourceOnDemandStartTimeout", "15s");
        c.put("sourceOnDemandCloseAfter", "20s");
        c.put("rtspTransport", "tcp");
        return c;
    }

    @Test
    void aPathIsAddedThenReplacedAndTheConfigurationReachesTheServer() {
        client.upsertPath(PATH, conf("rtsp://10.8.0.11:8554/" + PATH));
        assertThat(MEDIA.hasPath(PATH)).isTrue();
        assertThat(MEDIA.pathConfig(PATH)).containsEntry("source", "rtsp://10.8.0.11:8554/" + PATH).containsEntry("sourceOnDemand", true)
                .containsEntry("sourceOnDemandStartTimeout", "15s").containsEntry("rtspTransport", "tcp");
        client.upsertPath(PATH, conf("rtsp://10.8.0.12:8554/" + PATH));
        assertThat(MEDIA.pathConfig(PATH)).containsEntry("source", "rtsp://10.8.0.12:8554/" + PATH);
        assertThat(MEDIA.calls()).contains("POST /v3/config/paths/add/" + PATH, "POST /v3/config/paths/replace/" + PATH);
    }

    @Test
    void deletingRemovesThePathAndDeletingAMissingPathIsNotAnError() {
        client.upsertPath(PATH, conf("rtsp://10.8.0.11:8554/x"));
        client.deletePath(PATH);
        assertThat(MEDIA.hasPath(PATH)).isFalse();
        client.deletePath(PATH);
    }

    @Test
    void listingReturnsNamesAndSources() {
        client.upsertPath(PATH, conf("rtsp://10.8.0.11:8554/one"));
        client.upsertPath("b".repeat(32) + "-main", conf("rtsp://10.8.0.11:8554/two"));
        List<PathConf> paths = client.listPaths();
        assertThat(paths).extracting(PathConf::name).containsExactlyInAnyOrder(PATH, "b".repeat(32) + "-main");
        assertThat(paths).filteredOn(p -> p.name().equals(PATH)).extracting(PathConf::source).containsExactly("rtsp://10.8.0.11:8554/one");
    }

    @Test
    void kickingDisconnectsEverySessionOnThatPathOnly() {
        MEDIA.addWebrtcSession("w1", PATH);
        MEDIA.addWebrtcSession("w2", "other-path");
        MEDIA.addHlsSession("h1", PATH);
        MEDIA.addHlsSession("h2", "other-path");
        assertThat(client.kickPath(PATH)).isEqualTo(2);
        assertThat(MEDIA.webrtcSessionIds()).containsExactly("w2");
        assertThat(MEDIA.hlsSessionIds()).containsExactly("h2");
        assertThat(client.kickPath(PATH)).as("nothing left to kick").isZero();
    }

    @Test
    void theServiceAccountIsSentAsBasicAuthentication() {
        client.listPaths();
        String expected = "Basic " + Base64.getEncoder().encodeToString("svc:pw".getBytes(StandardCharsets.UTF_8));
        assertThat(MEDIA.authorizations()).isNotEmpty().allMatch(expected::equals);
    }

    @Test
    void pingReflectsWhetherTheApiAnswers() {
        assertThat(client.ping()).isTrue();
        MEDIA.setUnavailable(true);
        assertThat(client.ping()).isFalse();
    }

    @Test
    void aRefusedChangeIsAnErrorWithAGenericMessage() {
        MEDIA.setUnavailable(true);
        assertThatThrownBy(() -> client.upsertPath(PATH, conf("rtsp://10.8.0.11:8554/x")))
                .isInstanceOf(MediaServerException.class).hasMessageNotContaining("10.8.0.11").hasMessageNotContaining(MEDIA.baseUrl());
        assertThatThrownBy(() -> client.deletePath(PATH)).isInstanceOf(MediaServerException.class);
    }

    @Test
    void anUnreachableServerGivesAGenericErrorThatNamesNoAddressOrCredential() {
        MediaMtxClient dead = new MediaMtxClient(MediaPropsFixture.withApi("http://127.0.0.1:1"));
        assertThatThrownBy(() -> dead.listPaths()).isInstanceOf(MediaServerException.class)
                .hasMessage("the media server is not reachable").hasMessageNotContaining("127.0.0.1").hasMessageNotContaining("svc");
        assertThat(dead.ping()).isFalse();
    }

    @Test
    void aMissingConfigurationIsReportedAsSuch() {
        MediaMtxClient unconfigured = new MediaMtxClient(MediaPropsFixture.withApi(" "));
        assertThatThrownBy(() -> unconfigured.listPaths()).isInstanceOf(MediaServerException.class).hasMessageContaining("not configured");
    }

    @Test
    void onlySafePathNamesEverReachAUrl() {
        for (String bad : new String[] {null, "", "../etc/passwd", "a/b", "a b", "a?x=1", "a#b", "a%2Fb", "x".repeat(101)}) {
            assertThatThrownBy(() -> client.deletePath(bad)).as(String.valueOf(bad)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> client.kickPath(bad)).as(String.valueOf(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(MEDIA.calls()).isEmpty();
    }
}
