package com.opalzora.liveview.camera;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeMediaMtx;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The MediaMTX stand-in behaves as the documented Control API does for the calls the backend will make. */
class FakeMediaMtxTest {

    private static final FakeMediaMtx MEDIA = new FakeMediaMtx();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @AfterAll
    static void stop() {
        MEDIA.close();
    }

    @BeforeEach
    void reset() {
        MEDIA.reset();
    }

    private HttpResponse<String> call(String method, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(MEDIA.baseUrl() + path));
        b.method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
        if (body != null) b.header("Content-Type", "application/json");
        return HTTP.send(b.build(), BodyHandlers.ofString());
    }

    @Test
    void aPulledPathCanBeAddedPatchedReadAndDeleted() throws Exception {
        String conf = """
                {"source":"rtsp://10.100.7.1:8554/abc-sub","sourceOnDemand":true,"sourceOnDemandStartTimeout":"15s",
                 "sourceOnDemandCloseAfter":"20s","rtspTransport":"tcp"}""";
        assertThat(call("POST", "/v3/config/paths/add/abc-sub", conf).statusCode()).isEqualTo(200);
        assertThat(call("POST", "/v3/config/paths/add/abc-sub", conf).statusCode()).isEqualTo(400); // already configured

        JsonNode got = JSON.readTree(call("GET", "/v3/config/paths/get/abc-sub", null).body());
        assertThat(got.get("name").asString()).isEqualTo("abc-sub");
        assertThat(got.get("sourceOnDemand").asBoolean()).isTrue();
        assertThat(got.get("rtspTransport").asString()).isEqualTo("tcp");

        assertThat(call("PATCH", "/v3/config/paths/patch/abc-sub", "{\"sourceOnDemandCloseAfter\":\"30s\"}").statusCode()).isEqualTo(200);
        assertThat(MEDIA.pathConfig("abc-sub")).containsEntry("sourceOnDemandCloseAfter", "30s").containsEntry("rtspTransport", "tcp");

        assertThat(call("POST", "/v3/config/paths/replace/abc-sub", "{\"source\":\"rtsp://10.100.7.1:8554/other\"}").statusCode()).isEqualTo(200);
        assertThat(MEDIA.pathConfig("abc-sub")).containsOnlyKeys("source");

        assertThat(call("DELETE", "/v3/config/paths/delete/abc-sub", null).statusCode()).isEqualTo(200);
        assertThat(MEDIA.hasPath("abc-sub")).isFalse();
        assertThat(call("GET", "/v3/config/paths/get/abc-sub", null).statusCode()).isEqualTo(404);
        assertThat(call("PATCH", "/v3/config/paths/patch/abc-sub", "{}").statusCode()).isEqualTo(404);
        assertThat(call("DELETE", "/v3/config/paths/delete/abc-sub", null).statusCode()).isEqualTo(404);
    }

    @Test
    void pathStateReportsOnlineAndTheNumberOfReaders() throws Exception {
        call("POST", "/v3/config/paths/add/cam-main", "{\"source\":\"rtsp://x\"}");
        JsonNode idle = JSON.readTree(call("GET", "/v3/paths/get/cam-main", null).body());
        assertThat(idle.get("online").asBoolean()).isFalse();
        assertThat(idle.get("available").asBoolean()).isFalse();
        assertThat(idle.get("readerCount").asInt()).isZero();
        assertThat(idle.get("source").isNull()).isTrue();

        MEDIA.setOnline("cam-main", true);
        MEDIA.addWebrtcSession("w1", "cam-main");
        MEDIA.addHlsSession("h1", "cam-main");
        MEDIA.addWebrtcSession("w2", "another");
        JsonNode busy = JSON.readTree(call("GET", "/v3/paths/get/cam-main", null).body());
        assertThat(busy.get("online").asBoolean()).isTrue();
        assertThat(busy.get("readerCount").asInt()).isEqualTo(2);
        assertThat(busy.get("source").get("type").asString()).isEqualTo("rtspSource");

        assertThat(call("GET", "/v3/paths/get/not-configured", null).statusCode()).isEqualTo(404);
        JsonNode list = JSON.readTree(call("GET", "/v3/paths/list", null).body());
        assertThat(list.get("itemCount").asInt()).isEqualTo(1);
        assertThat(list.get("items").get(0).get("name").asString()).isEqualTo("cam-main");
    }

    @Test
    void sessionsCanBeListedAndKicked() throws Exception {
        MEDIA.addWebrtcSession("w1", "p");
        MEDIA.addHlsSession("h1", "p");
        assertThat(JSON.readTree(call("GET", "/v3/webrtc/sessions/list", null).body()).get("itemCount").asInt()).isEqualTo(1);
        assertThat(JSON.readTree(call("GET", "/v3/hls/sessions/list", null).body()).get("itemCount").asInt()).isEqualTo(1);

        assertThat(call("POST", "/v3/webrtc/sessions/kick/w1", null).statusCode()).isEqualTo(200);
        assertThat(call("POST", "/v3/webrtc/sessions/kick/w1", null).statusCode()).isEqualTo(404);
        assertThat(MEDIA.webrtcSessionIds()).isEmpty();
        assertThat(call("POST", "/v3/hls/sessions/kick/h1", null).statusCode()).isEqualTo(200);
        assertThat(MEDIA.hlsSessionIds()).isEmpty();
    }

    @Test
    void removingAPathDisconnectsItsReadersAndOutagesAreSimulated() throws Exception {
        call("POST", "/v3/config/paths/add/p", "{}");
        MEDIA.addWebrtcSession("w1", "p");
        call("DELETE", "/v3/config/paths/delete/p", null);
        assertThat(MEDIA.webrtcSessionIds()).isEmpty();

        MEDIA.setUnavailable(true);
        assertThat(call("GET", "/v3/paths/list", null).statusCode()).isEqualTo(503);
        MEDIA.setUnavailable(false);
        assertThat(call("GET", "/v3/paths/list", null).statusCode()).isEqualTo(200);
        assertThat(MEDIA.calls()).contains("POST /v3/config/paths/add/p", "DELETE /v3/config/paths/delete/p");
        assertThat(call("GET", "/v3/nonsense", null).statusCode()).isEqualTo(404);
    }
}
