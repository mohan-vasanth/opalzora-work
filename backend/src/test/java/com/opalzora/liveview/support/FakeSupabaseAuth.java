package com.opalzora.liveview.support;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * TEST ONLY: a small local stand-in for Supabase Auth (GoTrue). It implements the endpoints the backend
 * calls (password and refresh-token grants, logout scopes, admin password update) and publishes a JWKS,
 * so the production HTTP client and JWT verification run unchanged in tests and local end-to-end runs.
 */
public final class FakeSupabaseAuth implements AutoCloseable {

    public static final String PUBLISHABLE_KEY = "sb_publishable_local_test_only";
    public static final String SECRET_KEY = "sb_secret_local_test_only";
    public static final String DEFAULT_PASSWORD = "Test-Passw0rd-2026";
    public static final String TEMP_PASSWORD = "Temp-Passw0rd-2026";

    public static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final UUID CUSTOMER_A = UUID.fromString("00000000-0000-4000-8000-000000000002");
    public static final UUID CUSTOMER_B = UUID.fromString("00000000-0000-4000-8000-000000000003");
    public static final UUID NEW_CUSTOMER = UUID.fromString("00000000-0000-4000-8000-000000000004");
    public static final UUID INACTIVE = UUID.fromString("00000000-0000-4000-8000-000000000005");
    public static final UUID NO_PROFILE = UUID.fromString("00000000-0000-4000-8000-000000000006");

    private static FakeSupabaseAuth shared;

    private record Account(UUID id, String email) {}

    private record Session(UUID sessionId, UUID userId) {}

    private final HttpServer server;
    private final FakeSupabaseStorage storage = new FakeSupabaseStorage(SECRET_KEY);
    private final RSAKey signingKey;
    private final RSAKey foreignKey;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, String> passwords = new ConcurrentHashMap<>();
    private final Map<String, Session> refreshTokens = new ConcurrentHashMap<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private volatile Duration accessTtl = Duration.ofHours(1);
    private volatile boolean unavailable;
    /** Next password grant using this password fails with 503 (simulates an outage mid password change). */
    private volatile String failNextGrantWithPassword;
    /** Next successful password grant issues tokens for this user instead (simulates an identity mismatch). */
    private volatile UUID nextGrantSubject;

    private FakeSupabaseAuth() {
        try {
            this.signingKey = new RSAKeyGenerator(2048).keyID("local-test-key").generate();
            this.foreignKey = new RSAKeyGenerator(2048).keyID("local-test-key").generate(); // same kid, different key
            this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/auth/v1/", this::handle);
        server.createContext("/storage/v1/", storage::handle);
        server.start();
        reset();
    }

    /** The Storage stand-in served from the same base URL (like one Supabase project URL). */
    public FakeSupabaseStorage storage() {
        return storage;
    }

    public static synchronized FakeSupabaseAuth shared() {
        if (shared == null) shared = new FakeSupabaseAuth();
        return shared;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String issuer() {
        return baseUrl() + "/auth/v1";
    }

    /** Restores the default accounts and passwords and forgets every session. */
    public void reset() {
        accounts.clear();
        passwords.clear();
        refreshTokens.clear();
        banned.clear();
        calls.clear();
        storage.reset();
        accessTtl = Duration.ofHours(1);
        unavailable = false;
        failNextGrantWithPassword = null;
        nextGrantSubject = null;
        add(ADMIN, "admin@opalzora.test", DEFAULT_PASSWORD);
        add(CUSTOMER_A, "customer.a@opalzora.test", DEFAULT_PASSWORD);
        add(CUSTOMER_B, "customer.b@opalzora.test", DEFAULT_PASSWORD);
        add(NEW_CUSTOMER, "new.customer@opalzora.test", TEMP_PASSWORD);
        add(INACTIVE, "inactive@opalzora.test", DEFAULT_PASSWORD);
        add(NO_PROFILE, "noprofile@opalzora.test", DEFAULT_PASSWORD);
    }

    private void add(UUID id, String email, String password) {
        accounts.put(email, new Account(id, email));
        passwords.put(id, password);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    public void setUnavailable(boolean unavailable) {
        this.unavailable = unavailable;
    }

    /** Called when the admin API creates a user (real Supabase also creates the auth.users row the profile references). */
    public interface UserCreatedListener { void created(UUID id, String email); }

    private volatile UserCreatedListener userCreatedListener;
    private final java.util.Set<UUID> banned = ConcurrentHashMap.newKeySet();

    public void onUserCreated(UserCreatedListener l) {
        this.userCreatedListener = l;
    }

    public boolean isBanned(UUID userId) {
        return banned.contains(userId);
    }

    public boolean userExists(String email) {
        return accounts.containsKey(email);
    }

    public void failNextPasswordGrantWith(String password) {
        this.failNextGrantWithPassword = password;
    }

    public void issueNextPasswordGrantFor(UUID userId) {
        this.nextGrantSubject = userId;
    }

    public boolean hasActiveRefreshToken(String refreshToken) {
        return refreshTokens.containsKey(refreshToken);
    }

    public String passwordOf(UUID userId) {
        return passwords.get(userId);
    }

    // ------------------------------------------------------------------ token minting (also used by tests)

    public String mintAccessToken(UUID userId, UUID sessionId, Instant issuedAt, Instant expiresAt, Map<String, Object> extraClaims) {
        return sign(signingKey, claims(userId, sessionId, issuedAt, expiresAt, issuer(), "authenticated", extraClaims));
    }

    /** Same claims, signed with a key the backend has never seen. */
    public String mintWithForeignKey(UUID userId) {
        Instant now = Instant.now();
        return sign(foreignKey, claims(userId, UUID.randomUUID(), now, now.plusSeconds(3600), issuer(), "authenticated", Map.of()));
    }

    public String mintWithIssuerAndAudience(UUID userId, String issuer, String audience) {
        Instant now = Instant.now();
        return sign(signingKey, claims(userId, UUID.randomUUID(), now, now.plusSeconds(3600), issuer, audience, Map.of()));
    }

    private JWTClaimsSet claims(UUID userId, UUID sessionId, Instant iat, Instant exp, String iss, String aud, Map<String, Object> extra) {
        String email = accounts.values().stream().filter(a -> a.id().equals(userId)).map(Account::email).findFirst().orElse("unknown@test");
        JWTClaimsSet.Builder b = new JWTClaimsSet.Builder()
                .issuer(iss)
                .audience(aud)
                .subject(userId.toString())
                .claim("email", email)
                .claim("role", "authenticated")
                .claim("aal", "aal1")
                .claim("session_id", sessionId.toString())
                .issueTime(Date.from(iat))
                .expirationTime(Date.from(exp));
        extra.forEach(b::claim);
        return b.build();
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> issue(UUID userId, UUID sessionId) {
        Instant now = Instant.now();
        String access = mintAccessToken(userId, sessionId, now, now.plus(accessTtl), Map.of());
        String refresh = UUID.randomUUID().toString().replace("-", "");
        refreshTokens.put(refresh, new Session(sessionId, userId));
        return Map.of("access_token", access, "token_type", "bearer", "expires_in", accessTtl.toSeconds(), "refresh_token", refresh,
                "user", Map.of("id", userId.toString()));
    }

    // ------------------------------------------------------------------ HTTP handling

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (unavailable) {
                respond(ex, 503, Map.of("msg", "unavailable"));
                return;
            }
            if (path.equals("/auth/v1/.well-known/jwks.json") && method.equals("GET")) {
                respondRaw(ex, 200, new JWKSet(signingKey.toPublicJWK()).toString());
                return;
            }
            if (path.equals("/auth/v1/token") && method.equals("POST")) {
                token(ex);
                return;
            }
            if (path.equals("/auth/v1/logout") && method.equals("POST")) {
                logout(ex);
                return;
            }
            if (path.equals("/auth/v1/admin/users") && method.equals("POST")) {
                adminCreate(ex);
                return;
            }
            if (path.startsWith("/auth/v1/admin/users/") && method.equals("PUT")) {
                adminUpdate(ex, path.substring("/auth/v1/admin/users/".length()));
                return;
            }
            if (path.startsWith("/auth/v1/admin/users/") && method.equals("DELETE")) {
                adminDelete(ex, path.substring("/auth/v1/admin/users/".length()));
                return;
            }
            respond(ex, 404, Map.of("msg", "not found"));
        } catch (RuntimeException e) {
            respond(ex, 500, Map.of("msg", "fake error"));
        }
    }

    private void token(HttpExchange ex) throws IOException {
        if (!PUBLISHABLE_KEY.equals(ex.getRequestHeaders().getFirst("apikey"))) {
            respond(ex, 401, Map.of("msg", "invalid apikey"));
            return;
        }
        String grant = query(ex.getRequestURI(), "grant_type");
        Map<String, String> body = json.readValue(ex.getRequestBody(), new TypeReference<Map<String, String>>() {});
        if ("password".equals(grant)) {
            String failWith = failNextGrantWithPassword;
            if (failWith != null && failWith.equals(body.get("password"))) {
                failNextGrantWithPassword = null;
                calls.add("token:password:outage");
                respond(ex, 503, Map.of("msg", "temporarily unavailable"));
                return;
            }
            Account a = accounts.get(String.valueOf(body.get("email")));
            if (a == null || !String.valueOf(body.get("password")).equals(passwords.get(a.id()))) {
                calls.add("token:password:fail");
                respond(ex, 400, Map.of("code", 400, "error_code", "invalid_credentials", "msg", "Invalid login credentials"));
                return;
            }
            if (banned.contains(a.id())) {
                calls.add("token:password:banned");
                respond(ex, 400, Map.of("code", 400, "error_code", "user_banned", "msg", "User is banned"));
                return;
            }
            calls.add("token:password:" + a.email());
            UUID subject = a.id();
            if (nextGrantSubject != null) {
                subject = nextGrantSubject;
                nextGrantSubject = null;
            }
            respond(ex, 200, issue(subject, UUID.randomUUID()));
        } else if ("refresh_token".equals(grant)) {
            Session s = refreshTokens.remove(String.valueOf(body.get("refresh_token")));
            if (s != null && banned.contains(s.userId())) {
                calls.add("token:refresh:banned");
                respond(ex, 400, Map.of("code", 400, "error_code", "user_banned", "msg", "User is banned"));
                return;
            }
            if (s == null) {
                calls.add("token:refresh:fail");
                respond(ex, 400, Map.of("code", 400, "error_code", "refresh_token_not_found", "msg", "Invalid Refresh Token"));
                return;
            }
            calls.add("token:refresh:" + s.sessionId());
            respond(ex, 200, issue(s.userId(), s.sessionId()));
        } else {
            respond(ex, 400, Map.of("msg", "unsupported grant"));
        }
    }

    private void logout(HttpExchange ex) throws IOException {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        String scope = query(ex.getRequestURI(), "scope");
        try {
            SignedJWT jwt = SignedJWT.parse(auth.substring("Bearer ".length()));
            if (!jwt.verify(new RSASSAVerifier(signingKey.toRSAPublicKey()))) throw new IllegalArgumentException("bad signature");
            // Like Supabase: /logout needs a currently valid access token.
            if (jwt.getJWTClaimsSet().getExpirationTime().before(new Date())) throw new IllegalArgumentException("expired");
            UUID user = UUID.fromString(jwt.getJWTClaimsSet().getSubject());
            UUID sid = UUID.fromString(jwt.getJWTClaimsSet().getStringClaim("session_id"));
            switch (scope == null ? "global" : scope) {
                case "local" -> refreshTokens.values().removeIf(s -> s.sessionId().equals(sid));
                case "others" -> refreshTokens.values().removeIf(s -> s.userId().equals(user) && !s.sessionId().equals(sid));
                default -> refreshTokens.values().removeIf(s -> s.userId().equals(user));
            }
            calls.add("logout:" + scope + ":" + sid);
            respondRaw(ex, 204, null);
        } catch (Exception e) {
            respond(ex, 401, Map.of("msg", "invalid token"));
        }
    }

    private void adminUpdate(HttpExchange ex, String id) throws IOException {
        if (!SECRET_KEY.equals(ex.getRequestHeaders().getFirst("apikey"))) {
            respond(ex, 401, Map.of("msg", "admin key required"));
            return;
        }
        UUID userId = UUID.fromString(id);
        Map<String, String> body = json.readValue(ex.getRequestBody(), new TypeReference<Map<String, String>>() {});
        if (body.containsKey("ban_duration")) {
            if ("none".equals(body.get("ban_duration"))) banned.remove(userId); else banned.add(userId);
            // like Supabase: a ban blocks refreshing, so existing refresh tokens stop working
            if (banned.contains(userId)) refreshTokens.values().removeIf(s -> s.userId().equals(userId));
            calls.add("admin:ban:" + userId + ":" + body.get("ban_duration"));
            respond(ex, 200, Map.of("id", userId.toString()));
            return;
        }
        String pw = body.get("password");
        if (pw == null || pw.length() < 6) {
            respond(ex, 422, Map.of("error_code", "weak_password", "msg", "Password should be at least 6 characters"));
            return;
        }
        passwords.put(userId, pw);
        calls.add("admin:update_password:" + userId);
        respond(ex, 200, Map.of("id", userId.toString()));
    }

    private void adminCreate(HttpExchange ex) throws IOException {
        if (!SECRET_KEY.equals(ex.getRequestHeaders().getFirst("apikey"))) {
            respond(ex, 401, Map.of("msg", "admin key required"));
            return;
        }
        Map<String, Object> body = json.readValue(ex.getRequestBody(), new TypeReference<Map<String, Object>>() {});
        String email = String.valueOf(body.get("email"));
        String pw = String.valueOf(body.get("password"));
        if (accounts.containsKey(email)) {
            respond(ex, 422, Map.of("error_code", "email_exists", "msg", "A user with this email address has already been registered"));
            return;
        }
        if (pw.length() < 6) {
            respond(ex, 422, Map.of("error_code", "weak_password", "msg", "weak"));
            return;
        }
        UUID id = UUID.randomUUID();
        UserCreatedListener l = userCreatedListener;
        if (l != null) l.created(id, email);
        add(id, email, pw);
        calls.add("admin:create_user:" + id);
        respond(ex, 200, Map.of("id", id.toString(), "email", email));
    }

    private void adminDelete(HttpExchange ex, String id) throws IOException {
        if (!SECRET_KEY.equals(ex.getRequestHeaders().getFirst("apikey"))) {
            respond(ex, 401, Map.of("msg", "admin key required"));
            return;
        }
        UUID userId = UUID.fromString(id);
        accounts.values().removeIf(a -> a.id().equals(userId));
        passwords.remove(userId);
        refreshTokens.values().removeIf(s -> s.userId().equals(userId));
        calls.add("admin:delete_user:" + userId);
        respondRaw(ex, 200, "{}");
    }

    private static String query(URI uri, String name) {
        if (uri.getRawQuery() == null) return null;
        for (String part : uri.getRawQuery().split("&")) {
            String[] kv = part.split("=", 2);
            if (kv[0].equals(name)) return kv.length > 1 ? kv[1] : "";
        }
        return null;
    }

    private void respond(HttpExchange ex, int status, Object body) throws IOException {
        respondRaw(ex, status, json.writeValueAsString(body));
    }

    private static void respondRaw(HttpExchange ex, int status, String body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/json");
        if (body == null) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
