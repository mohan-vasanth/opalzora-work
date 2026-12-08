package com.opalzora.liveview.camera.media;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Client for the central MediaMTX Control API (v3). Only endpoints and field names from MediaMTX's official OpenAPI
 * description are used. Calls carry the service account in a Basic header (MediaMTX forwards it to our webhook, which
 * is the only place it is checked). Redirects are never followed, every call has a timeout, and failures raise
 * {@link MediaServerException} whose message never contains an address, a credential or a response body.
 */
@Component
public class MediaMtxClient {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() {};
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 100;

    /** A configured path: only the fields this application manages. */
    public record PathConf(String name, String source) {}

    private final MediaProperties props;
    private volatile RestClient client;

    public MediaMtxClient(MediaProperties props) {
        this.props = props;
    }

    // ------------------------------------------------------------------ paths

    /** Creates the path, or replaces its configuration if it already exists. */
    public void upsertPath(String name, Map<String, Object> conf) {
        checkName(name);
        call(() -> {
            Integer status = client().get().uri("/v3/config/paths/get/{name}", name).exchange((req, res) -> res.getStatusCode().value());
            String verb = status != null && status == 404 ? "add" : "replace";
            Integer written = client().post().uri("/v3/config/paths/" + verb + "/{name}", name)
                    .contentType(MediaType.APPLICATION_JSON).body(conf)
                    .exchange((req, res) -> res.getStatusCode().value());
            if (written == null || written / 100 != 2) throw new MediaServerException("the media server refused a path change");
            return null;
        });
    }

    /** Removes the path (readers are disconnected by the media server). A path that does not exist is not an error. */
    public void deletePath(String name) {
        checkName(name);
        call(() -> {
            Integer status = client().delete().uri("/v3/config/paths/delete/{name}", name).exchange((req, res) -> res.getStatusCode().value());
            if (status == null || (status / 100 != 2 && status != 404)) throw new MediaServerException("the media server refused a path removal");
            return null;
        });
    }

    /** All configured paths with their source. */
    public List<PathConf> listPaths() {
        List<PathConf> out = new ArrayList<>();
        for (Map<String, Object> item : pages("/v3/config/paths/list")) {
            Object name = item.get("name");
            if (name instanceof String n) out.add(new PathConf(n, item.get("source") instanceof String s ? s : null));
        }
        return out;
    }

    // ------------------------------------------------------------------ sessions

    /** Disconnects every WebRTC and HLS session reading {@code path}. Returns how many were disconnected. */
    public int kickPath(String path) {
        checkName(path);
        int kicked = 0;
        for (String protocol : List.of("webrtc", "hls")) {
            for (Map<String, Object> s : pages("/v3/" + protocol + "/sessions/list")) {
                if (path.equals(s.get("path")) && s.get("id") instanceof String id) {
                    Integer status = call(() -> client().post().uri("/v3/" + protocol + "/sessions/kick/{id}", id).exchange((req, res) -> res.getStatusCode().value()));
                    if (status != null && status / 100 == 2) kicked++;
                }
            }
        }
        return kicked;
    }

    /** True when the Control API answers. */
    public boolean ping() {
        try {
            Integer status = client().get().uri("/v3/paths/list?itemsPerPage=1").exchange((req, res) -> res.getStatusCode().value());
            return status != null && status / 100 == 2;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ internals

    private List<Map<String, Object>> pages(String path) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            int p = page;
            Map<String, Object> body = call(() -> client().get().uri(path + "?page={p}&itemsPerPage={n}", p, PAGE_SIZE).retrieve().body(MAP));
            if (body == null) break;
            if (body.get("items") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        Map<String, Object> copy = new LinkedHashMap<>();
                        m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                        items.add(copy);
                    }
                }
            }
            int pageCount = body.get("pageCount") instanceof Number n ? n.intValue() : 1;
            if (page + 1 >= pageCount) break;
        }
        return items;
    }

    private <T> T call(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (MediaServerException e) {
            throw e;
        } catch (RestClientException | IllegalStateException e) {
            throw new MediaServerException("the media server is not reachable");
        }
    }

    /** Only the names this application generates (or MediaMTX's own) are ever put in a URL path. */
    private static void checkName(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_.-]{1,100}")) throw new IllegalArgumentException("Invalid media path name");
    }

    private RestClient client() {
        RestClient c = client;
        if (c != null) return c;
        synchronized (this) {
            if (client == null) {
                if (props.blank(props.apiUrl())) throw new MediaServerException("the media server is not configured");
                JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
                factory.setReadTimeout(Duration.ofSeconds(8));
                RestClient.Builder b = RestClient.builder().baseUrl(MediaProperties.trimSlash(props.apiUrl())).requestFactory(factory);
                if (!props.blank(props.apiUser())) {
                    String basic = props.apiUser() + ":" + (props.apiPassword() == null ? "" : props.apiPassword());
                    b.defaultHeader(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder().encodeToString(basic.getBytes(StandardCharsets.UTF_8)));
                }
                client = b.build();
            }
            return client;
        }
    }
}
