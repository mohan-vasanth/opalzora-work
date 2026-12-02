package com.opalzora.liveview.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Minimal browser-like HTTP client for integration tests: keeps a cookie jar that honours cookie paths
 * and Max-Age=0 deletion, and (optionally) fetches and echoes the CSRF token like the React app does.
 */
public final class TestHttp {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Cookie(String name, String value, String path) {}

    public record Res(int status, Map<String, Object> json, List<String> setCookies, HttpHeaders headers, String raw) {

        @SuppressWarnings("unchecked")
        public Object at(String dotted) {
            Object cur = json;
            for (String part : dotted.split("\\.")) {
                if (!(cur instanceof Map<?, ?> m)) return null;
                cur = ((Map<String, Object>) m).get(part);
            }
            return cur;
        }

        public String code() {
            return (String) at("error.code");
        }

        public String setCookie(String name) {
            return setCookies.stream().filter(c -> c.startsWith(name + "=")).findFirst().orElse(null);
        }
    }

    private final String base;
    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, Cookie> jar = new LinkedHashMap<>();
    private boolean autoCsrf = true;

    public TestHttp(String base) {
        this.base = base;
    }

    public TestHttp withoutAutoCsrf() {
        this.autoCsrf = false;
        return this;
    }

    public Map<String, Cookie> jar() {
        return jar;
    }

    public void setCookie(String name, String value, String path) {
        jar.put(name, new Cookie(name, value, path));
    }

    public void removeCookie(String name) {
        jar.remove(name);
    }

    public String cookie(String name) {
        Cookie c = jar.get(name);
        return c == null ? null : c.value();
    }

    public Res get(String path) {
        return send("GET", path, null, Map.of());
    }

    public Res post(String path, Object body) {
        return send("POST", path, body, Map.of());
    }

    public Res put(String path, Object body) {
        return send("PUT", path, body, Map.of());
    }

    public Res login(String email, String password) {
        return post("/api/auth/login", Map.of("email", email, "password", password));
    }

    public Res send(String method, String path, Object body, Map<String, String> headers) {
        boolean mutating = !method.equals("GET") && !method.equals("OPTIONS") && !method.equals("HEAD");
        Map<String, String> h = new LinkedHashMap<>(headers);
        if (mutating && autoCsrf && !h.containsKey("X-XSRF-TOKEN")) {
            if (cookie("XSRF-TOKEN") == null) get("/api/auth/csrf");
            h.put("X-XSRF-TOKEN", cookie("XSRF-TOKEN"));
        }
        String payload = body == null ? null : body instanceof String s ? s : JSON.writeValueAsString(body);
        return raw(method, path, payload, h);
    }

    public Res raw(String method, String path, String payload, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(payload));
        if (payload != null && !headers.containsKey("Content-Type")) b.header("Content-Type", "application/json");
        headers.forEach((k, v) -> {
            if (v != null) b.header(k, v);
        });
        String cookieHeader = cookieHeaderFor(path);
        if (!cookieHeader.isEmpty()) b.header("Cookie", cookieHeader);
        try {
            HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
            List<String> setCookies = r.headers().allValues("set-cookie");
            setCookies.forEach(this::store);
            Map<String, Object> json = null;
            if (r.body() != null && r.body().startsWith("{")) {
                json = JSON.readValue(r.body(), new TypeReference<Map<String, Object>>() {});
            }
            return new Res(r.statusCode(), json, setCookies, r.headers(), r.body());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private String cookieHeaderFor(String requestPath) {
        String p = requestPath.split("\\?")[0];
        List<String> parts = new ArrayList<>();
        for (Cookie c : jar.values()) {
            String cp = c.path() == null || c.path().isEmpty() ? "/" : c.path();
            if (p.equals(cp) || p.startsWith(cp.endsWith("/") ? cp : cp + "/")) parts.add(c.name() + "=" + c.value());
        }
        return String.join("; ", parts);
    }

    private void store(String header) {
        String[] attrs = header.split(";");
        String[] nv = attrs[0].split("=", 2);
        String name = nv[0].trim();
        String value = nv.length > 1 ? nv[1].trim() : "";
        String path = "/";
        boolean delete = value.isEmpty();
        for (int i = 1; i < attrs.length; i++) {
            String a = attrs[i].trim();
            String lower = a.toLowerCase(Locale.ROOT);
            if (lower.startsWith("path=")) path = a.substring(5);
            if (lower.equals("max-age=0")) delete = true;
        }
        if (delete) jar.remove(name);
        else jar.put(name, new Cookie(name, value, path));
    }
}
