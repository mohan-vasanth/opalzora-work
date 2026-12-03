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

    public record FilePart(String field, String filename, String contentType, byte[] data) {}

    /** multipart/form-data POST with the CSRF header added automatically (like the admin screens will do). */
    public Res multipart(String path, Map<String, String> fields, List<FilePart> files) {
        return multipart(path, fields, files, true);
    }

    public Res multipart(String path, Map<String, String> fields, List<FilePart> files, boolean withCsrf) {
        String boundary = "----lvtest" + System.nanoTime();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        java.nio.charset.Charset utf8 = java.nio.charset.StandardCharsets.UTF_8;
        try {
            for (Map.Entry<String, String> f : fields.entrySet()) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey() + "\"\r\n\r\n" + f.getValue() + "\r\n").getBytes(utf8));
            }
            for (FilePart p : files) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + p.field() + "\"; filename=\"" + p.filename()
                        + "\"\r\nContent-Type: " + p.contentType() + "\r\n\r\n").getBytes(utf8));
                out.write(p.data());
                out.write("\r\n".getBytes(utf8));
            }
            out.write(("--" + boundary + "--\r\n").getBytes(utf8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (withCsrf) {
            if (cookie("XSRF-TOKEN") == null) get("/api/auth/csrf");
            h.put("X-XSRF-TOKEN", cookie("XSRF-TOKEN"));
        }
        return rawBytes("POST", path, out.toByteArray(), h);
    }

    public Res raw(String method, String path, String payload, Map<String, String> headers) {
        Map<String, String> h = new LinkedHashMap<>(headers);
        if (payload != null && !h.containsKey("Content-Type")) h.put("Content-Type", "application/json");
        return rawBytes(method, path, payload == null ? null : payload.getBytes(java.nio.charset.StandardCharsets.UTF_8), h);
    }

    public Res rawBytes(String method, String path, byte[] payload, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(payload));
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
