package com.opalzora.liveview.config;

import java.nio.charset.StandardCharsets;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Refuses to start with settings that would weaken security outside local development and tests. */
@Component
public class StartupSafetyCheck {

    public StartupSafetyCheck(AppProperties props, Environment env) {
        boolean localOrTest = env.acceptsProfiles(Profiles.of("local", "test"));
        if (!props.cookies().secure() && !localOrTest) {
            throw new IllegalStateException("liveview.cookies.secure=false is only allowed with the 'local' or 'test' profile");
        }
        if (props.supabase().jwtVerification() == AppProperties.JwtVerification.LEGACY_HS256) {
            String secret = props.supabase().legacyJwtSecret();
            if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
                throw new IllegalStateException("LEGACY_HS256 requires liveview.supabase.legacy-jwt-secret (at least 32 bytes)");
            }
        }
        if (!localOrTest && !props.supabase().url().startsWith("https://")) {
            throw new IllegalStateException("liveview.supabase.url must use https");
        }
        if (!localOrTest) requireExactProxyAddresses(env.getProperty(TRUSTED_PROXIES));
    }

    static final String TRUSTED_PROXIES = "server.tomcat.remoteip.internal-proxies";
    private static final java.util.regex.Pattern EXACT_ADDRESS = java.util.regex.Pattern.compile(
            "^(\\d{1,3}(\\\\\\.\\d{1,3}){3}|[0-9A-Fa-f:]{2,39})$");

    /**
     * Client addresses are taken from X-Forwarded-For only when the connection comes from one of these proxies. Each
     * entry must be one exact address (dots escaped, as LIVEVIEW_TRUSTED_PROXY_IPS documents); a pattern such as ".*" or
     * a whole private range would let any host in that range choose the client address the allow-lists and rate limits see.
     */
    static void requireExactProxyAddresses(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("server.tomcat.remoteip.internal-proxies (LIVEVIEW_TRUSTED_PROXY_IPS) must name the reverse proxy's exact address");
        }
        for (String entry : value.split("\\|", -1)) {
            if (!EXACT_ADDRESS.matcher(entry.strip()).matches()) {
                throw new IllegalStateException("LIVEVIEW_TRUSTED_PROXY_IPS may only list exact proxy addresses (escape dots, separate with |), not patterns or ranges");
            }
        }
    }
}
