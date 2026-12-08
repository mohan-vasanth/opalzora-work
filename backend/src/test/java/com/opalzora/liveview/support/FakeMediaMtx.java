package com.opalzora.liveview.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * TEST ONLY: a small local stand-in for the MediaMTX Control API, so the backend's MediaMTX client can be tested
 * without a media server. It implements only endpoints and field names taken from MediaMTX's official OpenAPI
 * description (v1.22.0): path configuration add / replace / patch / delete / get / list, path runtime state, and
 * listing and kicking WebRTC and HLS sessions. Error-case details (for example the body of a duplicate add) are NOT
 * documented upstream and are simplified here; they are verified against a real MediaMTX in the stream phase.
 * Media itself is not simulated: tests set "online" and add sessions directly.
 */
public final class FakeMediaMtx implements AutoCloseable {

    private record Session(String id, String path) {}

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpServer server;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final Map<String, Map<String, Object>> pathConfigs = new ConcurrentHashMap<>();
    private final Set<String> online = ConcurrentHashMap.newKeySet();
    private final Map<String, Session> webrtcSessions = new ConcurrentHashMap<>();
    private final Map<String, Session> hlsSessions = new ConcurrentHashMap<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private volatile boolean unavailable;

    public FakeMediaMtx() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/v3/", this::handle);
        server.setExecutor(executor);
        server.start();
    }

    /** Base URL of the control API, without a trailing slash. */
    public String baseUrl() {
        return "http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":" + server.getAddress().getPort();
    }

    // ------------------------------------------------------------------ test controls

    public void reset() {
        pathConfigs.clear();
        online.clear();
        webrtcSessions.clear();
        hlsSessions.clear();
        calls.clear();
        authorizations.clear();
        unavailable = false;
    }

    /** Pretends the path's source is (not) connected. Has no effect unless the path is configured. */
    public void setOnline(String path, boolean value) {
        if (value) online.add(path); else online.remove(path);
    }

    public void addWebrtcSession(String id, String path) {
        webrtcSessions.put(id, new Session(id, path));
    }

    public void addHlsSession(String id, String path) {
        hlsSessions.put(id, new Session(id, path));
    }

    public boolean hasPath(String name) {
        return pathConfigs.containsKey(name);
    }

    public Map<String, Object> pathConfig(String name) {
        Map<String, Object> c = pathConfigs.get(name);
        return c == null ? null : Map.copyOf(c);
    }

    public List<String> webrtcSessionIds() {
        return List.copyOf(webrtcSessions.keySet());
    }

    public List<String> hlsSessionIds() {
        return List.copyOf(hlsSessions.keySet());
    }

    /** The Authorization header of every request received (null when absent), in order. */
    public List<String> authorizations() {
        return List.copyOf(authorizations);
    }

    /** Every request received, as "METHOD /path". */
    public List<String> calls() {
        return List.copyOf(calls);
    }

    public void setUnavailable(boolean value) {
        this.unavailable = value;
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    // ------------------------------------------------------------------ HTTP

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            calls.add(method + " " + path);
            authorizations.add(ex.getRequestHeaders().getFirst("Authorization"));
            if (unavailable) {
                respond(ex, 503, Map.of("error", "unavailable"));
                return;
            }
            if (method.equals("POST") && path.startsWith("/v3/config/paths/add/")) {
                add(ex, name(path, "/v3/config/paths/add/"));
            } else if (method.equals("POST") && path.startsWith("/v3/config/paths/replace/")) {
                replace(ex, name(path, "/v3/config/paths/replace/"));
            } else if (method.equals("PATCH") && path.startsWith("/v3/config/paths/patch/")) {
                patch(ex, name(path, "/v3/config/paths/patch/"));
            } else if (method.equals("DELETE") && path.startsWith("/v3/config/paths/delete/")) {
                delete(ex, name(path, "/v3/config/paths/delete/"));
            } else if (method.equals("GET") && path.startsWith("/v3/config/paths/get/")) {
                getConfig(ex, name(path, "/v3/config/paths/get/"));
            } else if (method.equals("GET") && path.equals("/v3/config/paths/list")) {
                respond(ex, 200, list(pathConfigs.keySet().stream().sorted().map(this::configJson).toList()));
            } else if (method.equals("GET") && path.startsWith("/v3/paths/get/")) {
                getRuntime(ex, name(path, "/v3/paths/get/"));
            } else if (method.equals("GET") && path.equals("/v3/paths/list")) {
                respond(ex, 200, list(pathConfigs.keySet().stream().sorted().map(this::runtimeJson).toList()));
            } else if (method.equals("GET") && path.equals("/v3/webrtc/sessions/list")) {
                respond(ex, 200, list(sessionsJson(webrtcSessions)));
            } else if (method.equals("POST") && path.startsWith("/v3/webrtc/sessions/kick/")) {
                kick(ex, webrtcSessions, name(path, "/v3/webrtc/sessions/kick/"));
            } else if (method.equals("GET") && path.equals("/v3/hls/sessions/list")) {
                respond(ex, 200, list(sessionsJson(hlsSessions)));
            } else if (method.equals("POST") && path.startsWith("/v3/hls/sessions/kick/")) {
                kick(ex, hlsSessions, name(path, "/v3/hls/sessions/kick/"));
            } else {
                respond(ex, 404, Map.of("error", "not found"));
            }
        }
    }

    private static String name(String path, String prefix) {
        return path.substring(prefix.length());
    }

    private Map<String, Object> body(HttpExchange ex) throws IOException {
        byte[] raw = ex.getRequestBody().readAllBytes();
        if (raw.length == 0) return new LinkedHashMap<>();
        return json.readValue(raw, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    private void add(HttpExchange ex, String name) throws IOException {
        Map<String, Object> conf = body(ex);
        if (pathConfigs.putIfAbsent(name, conf) != null) {
            respond(ex, 400, Map.of("error", "path configuration already exists"));
            return;
        }
        respond(ex, 200, null);
    }

    private void replace(HttpExchange ex, String name) throws IOException {
        Map<String, Object> conf = body(ex);
        if (!pathConfigs.containsKey(name)) {
            respond(ex, 404, Map.of("error", "path configuration not found"));
            return;
        }
        pathConfigs.put(name, conf);
        respond(ex, 200, null);
    }

    private void patch(HttpExchange ex, String name) throws IOException {
        Map<String, Object> changes = body(ex);
        Map<String, Object> conf = pathConfigs.get(name);
        if (conf == null) {
            respond(ex, 404, Map.of("error", "path configuration not found"));
            return;
        }
        Map<String, Object> merged = new LinkedHashMap<>(conf);
        merged.putAll(changes);
        pathConfigs.put(name, merged);
        respond(ex, 200, null);
    }

    private void delete(HttpExchange ex, String name) throws IOException {
        if (pathConfigs.remove(name) == null) {
            respond(ex, 404, Map.of("error", "path configuration not found"));
            return;
        }
        online.remove(name);
        webrtcSessions.values().removeIf(s -> s.path().equals(name)); // readers of a removed path are disconnected
        hlsSessions.values().removeIf(s -> s.path().equals(name));
        respond(ex, 200, null);
    }

    private void getConfig(HttpExchange ex, String name) throws IOException {
        if (!pathConfigs.containsKey(name)) {
            respond(ex, 404, Map.of("error", "path configuration not found"));
            return;
        }
        respond(ex, 200, configJson(name));
    }

    private void getRuntime(HttpExchange ex, String name) throws IOException {
        if (!pathConfigs.containsKey(name)) {
            respond(ex, 404, Map.of("error", "path not found"));
            return;
        }
        respond(ex, 200, runtimeJson(name));
    }

    private void kick(HttpExchange ex, Map<String, Session> sessions, String id) throws IOException {
        if (sessions.remove(id) == null) {
            respond(ex, 404, Map.of("error", "session not found"));
            return;
        }
        respond(ex, 200, null);
    }

    private Map<String, Object> configJson(String name) {
        Map<String, Object> out = new LinkedHashMap<>(pathConfigs.get(name));
        out.put("name", name);
        return out;
    }

    private Map<String, Object> runtimeJson(String name) {
        boolean on = online.contains(name);
        long readers = webrtcSessions.values().stream().filter(s -> s.path().equals(name)).count()
                + hlsSessions.values().stream().filter(s -> s.path().equals(name)).count();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("confName", name);
        out.put("source", on ? Map.of("type", "rtspSource", "id", "") : null);
        out.put("available", on);
        out.put("online", on);
        out.put("readerCount", readers);
        out.put("inboundBytes", 0);
        out.put("outboundBytes", 0);
        return out;
    }

    private static List<Map<String, Object>> sessionsJson(Map<String, Session> sessions) {
        List<Map<String, Object>> out = new ArrayList<>();
        sessions.values().stream().sorted((a, b) -> a.id().compareTo(b.id())).forEach(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.id());
            m.put("path", s.path());
            out.add(m);
        });
        return out;
    }

    private static Map<String, Object> list(List<?> items) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("itemCount", items.size());
        out.put("pageCount", 1);
        out.put("items", items);
        return out;
    }

    private void respond(HttpExchange ex, int status, Object body) throws IOException {
        if (body == null) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        byte[] bytes = json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }
}
