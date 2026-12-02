package com.opalzora.liveview.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * All application settings come from environment variables (see application.yml and backend/.env.example).
 * Secrets are never logged and never sent to the browser.
 */
@Validated
@ConfigurationProperties(prefix = "liveview")
public record AppProperties(
        @Valid @NotNull Supabase supabase,
        @Valid @NotNull Cookies cookies,
        @Valid @NotNull Cors cors,
        @Valid @NotNull RateLimits rateLimits,
        @Valid @NotNull Contact contact) {

    public enum JwtVerification { JWKS, LEGACY_HS256 }

    /**
     * @param url             project URL, e.g. https://xyz.supabase.co
     * @param publishableKey  publishable (anon) key — used server-side only for Auth calls
     * @param secretKey       secret (service-role) key — server-side only, never exposed to React
     * @param jwtVerification JWKS (asymmetric signing keys, recommended) or LEGACY_HS256
     * @param legacyJwtSecret only for LEGACY_HS256
     */
    public record Supabase(
            @NotBlank String url,
            @NotBlank String publishableKey,
            @NotBlank String secretKey,
            @NotNull JwtVerification jwtVerification,
            String legacyJwtSecret,
            @NotNull Duration timeout) {

        public String authBaseUrl() {
            return (url.endsWith("/") ? url.substring(0, url.length() - 1) : url) + "/auth/v1";
        }

        @Override
        public String toString() {
            return "Supabase[url=" + url + ", jwtVerification=" + jwtVerification + ", keys=<redacted>]";
        }
    }

    /** @param secure must stay true outside local development; enforced at start-up. */
    public record Cookies(boolean secure, @NotNull Duration refreshMaxAge) {}

    /** Empty list = no cross-origin access (recommended: serve /api from the same origin as the app). */
    public record Cors(List<String> allowedOrigins) {
        public List<String> allowedOriginsOrEmpty() {
            return allowedOrigins == null ? List.of() : allowedOrigins.stream().filter(o -> o != null && !o.isBlank()).toList();
        }
    }

    /**
     * @param loginPerEmail       sign-in attempts per account from one address
     * @param loginPerEmailGlobal sign-in attempts per account from all addresses together
     */
    public record RateLimits(
            @Min(1) int loginPerIp,
            @Min(1) int loginPerEmail,
            @Min(1) int loginPerEmailGlobal,
            @NotNull Duration loginWindow,
            @Min(1) int refreshPerIp,
            @NotNull Duration refreshWindow,
            @Min(1) int passwordChangePerUser,
            @NotNull Duration passwordChangeWindow) {}

    /** Public company contact shown in the app (fallback when app_settings has none). */
    public record Contact(@NotBlank String phone, @NotBlank String address) {}
}
