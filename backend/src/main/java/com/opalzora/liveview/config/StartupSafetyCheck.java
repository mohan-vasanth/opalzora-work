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
    }
}
