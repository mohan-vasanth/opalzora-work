package com.opalzora.liveview.auth.idp;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.opalzora.liveview.config.AppProperties;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Supabase Auth (GoTrue) over HTTPS. The publishable key is used for user flows; the secret key is used
 * only for the admin password update. Neither key ever leaves the backend.
 */
@Component
public class SupabaseIdentityProvider implements IdentityProvider {

    private static final Logger log = LoggerFactory.getLogger(SupabaseIdentityProvider.class);

    private final RestClient userClient;
    private final RestClient adminClient;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("expires_in") Long expiresIn) {}

    public SupabaseIdentityProvider(AppProperties props) {
        AppProperties.Supabase s = props.supabase();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(s.timeout()).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(s.timeout());

        this.userClient = RestClient.builder()
                .baseUrl(s.authBaseUrl())
                .requestFactory(factory)
                .defaultHeader("apikey", s.publishableKey())
                .build();

        RestClient.Builder admin = RestClient.builder()
                .baseUrl(s.authBaseUrl())
                .requestFactory(factory)
                .defaultHeader("apikey", s.secretKey());
        // Legacy service_role keys are JWTs and must also be sent as a bearer token; new sb_secret_ keys go in apikey only.
        if (s.secretKey().chars().filter(c -> c == '.').count() == 2) {
            admin.defaultHeader("Authorization", "Bearer " + s.secretKey());
        }
        this.adminClient = admin.build();
    }

    @Override
    public Tokens signInWithPassword(String email, String password) {
        return token("password", Map.of("email", email, "password", password), IdpException.Kind.INVALID_CREDENTIALS);
    }

    @Override
    public Tokens refresh(String refreshToken) {
        return token("refresh_token", Map.of("refresh_token", refreshToken), IdpException.Kind.INVALID_SESSION);
    }

    private Tokens token(String grantType, Map<String, String> body, IdpException.Kind rejectedKind) {
        try {
            TokenResponse r = userClient.post()
                    .uri(u -> u.path("/token").queryParam("grant_type", grantType).build())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((req, res) -> {
                        HttpStatusCode status = res.getStatusCode();
                        if (status.is2xxSuccessful()) return res.bodyTo(TokenResponse.class);
                        throw failure(status, errorCode(res.getBody()), rejectedKind, "token " + grantType);
                    });
            if (r == null || r.accessToken() == null || r.refreshToken() == null) {
                throw new IdpException(IdpException.Kind.UNAVAILABLE, "token response incomplete");
            }
            return new Tokens(r.accessToken(), r.refreshToken(), r.expiresIn() == null ? 3600 : r.expiresIn());
        } catch (RestClientException e) {
            throw new IdpException(IdpException.Kind.UNAVAILABLE, e.getClass().getSimpleName());
        }
    }

    @Override
    public boolean signOut(String accessToken, SignOutScope scope) {
        try {
            Boolean ok = userClient.post()
                    .uri(u -> u.path("/logout").queryParam("scope", scope.name().toLowerCase(Locale.ROOT)).build())
                    .header("Authorization", "Bearer " + accessToken)
                    .exchange((req, res) -> {
                        if (res.getStatusCode().is2xxSuccessful()) return true;
                        log.warn("Identity provider sign-out ({}) returned HTTP {}", scope, res.getStatusCode().value());
                        return false;
                    });
            return Boolean.TRUE.equals(ok);
        } catch (RestClientException e) {
            log.warn("Identity provider sign-out ({}) failed: {}", scope, e.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public void setPassword(UUID userId, String newPassword) {
        try {
            adminClient.put()
                    .uri("/admin/users/{id}", userId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("password", newPassword))
                    .exchange((req, res) -> {
                        HttpStatusCode status = res.getStatusCode();
                        if (status.is2xxSuccessful()) return null;
                        String code = errorCode(res.getBody());
                        if (status.is4xxClientError() && "weak_password".equals(code)) {
                            throw new IdpException(IdpException.Kind.WEAK_PASSWORD, "password rejected");
                        }
                        throw failure(status, code, IdpException.Kind.UNAVAILABLE, "admin update");
                    });
        } catch (RestClientException e) {
            throw new IdpException(IdpException.Kind.UNAVAILABLE, e.getClass().getSimpleName());
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserResponse(@JsonProperty("id") String id) {}

    @Override
    public UUID createUser(String email, String password) {
        try {
            UserResponse r = adminClient.post()
                    .uri("/admin/users")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("email", email, "password", password, "email_confirm", true))
                    .exchange((req, res) -> {
                        HttpStatusCode status = res.getStatusCode();
                        if (status.is2xxSuccessful()) return res.bodyTo(UserResponse.class);
                        String code = errorCode(res.getBody());
                        if ("email_exists".equals(code) || "user_already_exists".equals(code)) {
                            throw new IdpException(IdpException.Kind.EMAIL_EXISTS, "create user");
                        }
                        if ("weak_password".equals(code)) throw new IdpException(IdpException.Kind.WEAK_PASSWORD, "create user");
                        throw failure(status, code, IdpException.Kind.UNAVAILABLE, "create user");
                    });
            if (r == null || r.id() == null) throw new IdpException(IdpException.Kind.UNAVAILABLE, "create user response incomplete");
            try {
                return UUID.fromString(r.id());
            } catch (IllegalArgumentException e) {
                throw new IdpException(IdpException.Kind.UNAVAILABLE, "create user returned a malformed id");
            }
        } catch (RestClientException e) {
            throw new IdpException(IdpException.Kind.UNAVAILABLE, e.getClass().getSimpleName());
        }
    }

    @Override
    public boolean deleteUser(UUID userId) {
        try {
            Boolean ok = adminClient.delete().uri("/admin/users/{id}", userId)
                    .exchange((req, res) -> res.getStatusCode().is2xxSuccessful());
            return Boolean.TRUE.equals(ok);
        } catch (RestClientException e) {
            log.warn("Identity provider user removal failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public boolean setBanned(UUID userId, boolean banned) {
        try {
            Boolean ok = adminClient.put().uri("/admin/users/{id}", userId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ban_duration", banned ? "876000h" : "none"))
                    .exchange((req, res) -> {
                        if (res.getStatusCode().is2xxSuccessful()) return true;
                        log.warn("Identity provider ban update returned HTTP {}", res.getStatusCode().value());
                        return false;
                    });
            return Boolean.TRUE.equals(ok);
        } catch (RestClientException e) {
            log.warn("Identity provider ban update failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** Supabase Auth error codes that mean "these credentials / this session are not accepted". */
    private static final Set<String> REJECTION_CODES = Set.of(
            "invalid_credentials", "invalid_grant", "refresh_token_not_found", "refresh_token_already_used",
            "session_not_found", "session_expired", "user_not_found", "user_banned", "email_not_confirmed",
            "phone_not_confirmed");

    private static final Pattern ERROR_CODE = Pattern.compile("\"(?:error_code|error)\"\\s*:\\s*\"([a-z_]{1,64})\"");

    /**
     * Maps an upstream failure without trusting its message:
     * 400/422 (Supabase's answer for bad credentials or tokens) and known rejection codes → {@code rejectedKind};
     * 401/403/404 without such a code → the backend's own key or URL was refused, i.e. a configuration
     * problem, reported as UNAVAILABLE and logged (never as "wrong password" or "expired session").
     */
    static IdpException failure(HttpStatusCode status, String errorCode, IdpException.Kind rejectedKind, String op) {
        int code = status.value();
        if (code == 429) return new IdpException(IdpException.Kind.RATE_LIMITED, op);
        if (code == 400 || code == 422 || (errorCode != null && REJECTION_CODES.contains(errorCode))) {
            return new IdpException(rejectedKind, op + " " + code);
        }
        if (code == 401 || code == 403 || code == 404) {
            log.error("Supabase Auth refused the backend's request ({} -> HTTP {}). Check SUPABASE_URL and the API keys.", op, code);
        }
        return new IdpException(IdpException.Kind.UNAVAILABLE, op + " " + code);
    }

    /** Reads Supabase's machine-readable error code from a (small) error body; never logged or returned to users. */
    private static String errorCode(InputStream body) {
        try (body) {
            String text = new String(body.readNBytes(4096), StandardCharsets.UTF_8);
            Matcher m = ERROR_CODE.matcher(text);
            return m.find() ? m.group(1) : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
