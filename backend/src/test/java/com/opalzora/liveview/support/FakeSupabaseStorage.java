package com.opalzora.liveview.support;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * TEST ONLY: a small local stand-in for Supabase Storage (private buckets). It implements the calls the backend
 * makes (upload, delete, batch sign) plus fetching a signed URL with a token that expires, so signed-URL expiry and
 * "no public access" can be tested without any network. It is mounted next to the Auth stand-in, like one Supabase URL.
 * Behaviour against a real Supabase project is UNVERIFIED.
 */
public final class FakeSupabaseStorage {

    private record Obj(byte[] data, String contentType) {}

    private record Token(String key, long expiresAtMillis) {}

    private final String secretKey;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Obj> objects = new ConcurrentHashMap<>();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<Integer> signExpiries = new CopyOnWriteArrayList<>();
    private volatile long clockOffsetMillis;
    private volatile boolean failNextUpload;
    private volatile boolean unavailable;

    FakeSupabaseStorage(String secretKey) {
        this.secretKey = secretKey;
    }

    void reset() {
        objects.clear();
        tokens.clear();
        calls.clear();
        signExpiries.clear();
        clockOffsetMillis = 0;
        failNextUpload = false;
        unavailable = false;
    }

    // ------------------------------------------------------------------ test controls

    public void put(String bucket, String path, byte[] data, String contentType) {
        objects.put(bucket + "/" + path, new Obj(data, contentType));
    }

    /** Removes an object directly (simulates a file that went missing from storage). */
    public void remove(String bucket, String path) {
        objects.remove(bucket + "/" + path);
    }

    public boolean has(String bucket, String path) {
        return objects.containsKey(bucket + "/" + path);
    }

    public List<String> keysIn(String bucket) {
        List<String> out = new ArrayList<>();
        objects.keySet().stream().filter(k -> k.startsWith(bucket + "/")).forEach(k -> out.add(k.substring(bucket.length() + 1)));
        return out;
    }

    public byte[] data(String bucket, String path) {
        Obj o = objects.get(bucket + "/" + path);
        return o == null ? null : o.data();
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    /** The expiresIn value (seconds) of every sign request the backend made. */
    public List<Integer> signExpiries() {
        return List.copyOf(signExpiries);
    }

    /** Moves this stand-in's clock forward so issued signed URLs expire. */
    public void advanceClock(Duration d) {
        clockOffsetMillis += d.toMillis();
    }

    public void failNextUpload() {
        failNextUpload = true;
    }

    public void setUnavailable(boolean unavailable) {
        this.unavailable = unavailable;
    }

    // ------------------------------------------------------------------ HTTP

    void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String full = ex.getRequestURI().getPath();
            String path = full.substring("/storage/v1".length()); // e.g. /object/sign/project-photos
            String method = ex.getRequestMethod();
            if (unavailable) {
                respond(ex, 503, Map.of("message", "unavailable"));
                return;
            }

            // a signed URL being fetched (what the browser does): GET /object/sign/{bucket}/{path}?token=...
            if (method.equals("GET") && path.startsWith("/object/sign/")) {
                fetchSigned(ex, path.substring("/object/sign/".length()), ex.getRequestURI());
                return;
            }
            // public and unauthenticated access must not work: buckets are private
            if (method.equals("GET") && path.startsWith("/object/public/")) {
                calls.add("public-access-attempt");
                respond(ex, 400, Map.of("statusCode", "404", "error", "Bucket not found", "message", "Bucket not found"));
                return;
            }
            if (method.equals("GET") && path.startsWith("/object/")) {
                respond(ex, 401, Map.of("error", "Unauthorized"));
                return;
            }

            if (!secretKey.equals(ex.getRequestHeaders().getFirst("apikey"))) {
                respond(ex, 401, Map.of("error", "Unauthorized", "message", "Invalid API key"));
                return;
            }
            if (method.equals("POST") && path.startsWith("/object/sign/")) {
                sign(ex, path.substring("/object/sign/".length()));
            } else if (method.equals("POST") && path.startsWith("/object/")) {
                upload(ex, path.substring("/object/".length()));
            } else if (method.equals("DELETE") && path.startsWith("/object/")) {
                delete(ex, path.substring("/object/".length()));
            } else {
                respond(ex, 404, Map.of("error", "not found"));
            }
        }
    }

    private void upload(HttpExchange ex, String bucketAndPath) throws IOException {
        byte[] body = ex.getRequestBody().readAllBytes();
        if (failNextUpload) {
            failNextUpload = false;
            calls.add("upload:failed");
            respond(ex, 500, Map.of("message", "storage error"));
            return;
        }
        if (objects.containsKey(bucketAndPath)) {
            respond(ex, 409, Map.of("error", "Duplicate", "message", "The resource already exists"));
            return;
        }
        String type = ex.getRequestHeaders().getFirst("Content-Type");
        objects.put(bucketAndPath, new Obj(body, type));
        calls.add("upload:" + bucketAndPath);
        respond(ex, 200, Map.of("Key", bucketAndPath));
    }

    private void delete(HttpExchange ex, String bucket) throws IOException {
        Map<String, List<String>> body = json.readValue(ex.getRequestBody(), new TypeReference<Map<String, List<String>>>() {});
        for (String p : body.getOrDefault("prefixes", List.of())) objects.remove(bucket + "/" + p);
        calls.add("delete:" + bucket + ":" + body.getOrDefault("prefixes", List.of()).size());
        respond(ex, 200, List.of());
    }

    private void sign(HttpExchange ex, String bucket) throws IOException {
        Map<String, Object> body = json.readValue(ex.getRequestBody(), new TypeReference<Map<String, Object>>() {});
        int expiresIn = ((Number) body.get("expiresIn")).intValue();
        signExpiries.add(expiresIn);
        @SuppressWarnings("unchecked")
        List<String> paths = (List<String>) body.get("paths");
        List<Map<String, Object>> out = new ArrayList<>();
        for (String p : paths) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("path", p);
            if (objects.containsKey(bucket + "/" + p)) {
                String token = java.util.UUID.randomUUID().toString().replace("-", "");
                tokens.put(token, new Token(bucket + "/" + p, System.currentTimeMillis() + clockOffsetMillis + expiresIn * 1000L));
                entry.put("signedURL", "/object/sign/" + bucket + "/" + p + "?token=" + token);
                entry.put("error", null);
            } else {
                entry.put("signedURL", null);
                entry.put("error", "Object not found");
            }
            out.add(entry);
        }
        calls.add("sign:" + bucket + ":" + paths.size());
        respond(ex, 200, out);
    }

    private void fetchSigned(HttpExchange ex, String bucketAndPath, URI uri) throws IOException {
        String token = queryValue(uri, "token");
        Token t = token == null ? null : tokens.get(token);
        Obj o = objects.get(bucketAndPath);
        boolean valid = t != null && t.key().equals(bucketAndPath) && System.currentTimeMillis() + clockOffsetMillis < t.expiresAtMillis();
        if (!valid || o == null) {
            calls.add("signed-fetch:denied");
            respond(ex, 400, Map.of("statusCode", "400", "error", "InvalidJWT", "message", "exp claim timestamp check failed"));
            return;
        }
        calls.add("signed-fetch:ok");
        ex.getResponseHeaders().set("Content-Type", o.contentType() == null ? "application/octet-stream" : o.contentType());
        ex.sendResponseHeaders(200, o.data().length);
        ex.getResponseBody().write(o.data());
    }

    private static String queryValue(URI uri, String name) {
        if (uri.getRawQuery() == null) return null;
        for (String part : uri.getRawQuery().split("&")) {
            String[] kv = part.split("=", 2);
            if (kv[0].equals(name)) return kv.length > 1 ? kv[1] : "";
        }
        return null;
    }

    private void respond(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }
}
