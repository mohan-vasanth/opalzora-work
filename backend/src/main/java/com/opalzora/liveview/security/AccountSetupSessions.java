package com.opalzora.liveview.security;

import com.opalzora.liveview.profile.Profile;
import com.opalzora.liveview.profile.ProfileRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/** Short-lived, non-refreshable browser sessions for the app-owned temporary credential. */
@Component
public class AccountSetupSessions {
    public static final Duration LIFETIME = Duration.ofMinutes(20);
    private static final String PREFIX = "lvsetup_";
    private static final Pattern FORMAT = Pattern.compile(PREFIX + "[A-Za-z0-9_-]{43}");

    private final ProfileRepository profiles;
    private final Clock clock;

    public AccountSetupSessions(ProfileRepository profiles, Clock clock) {
        this.profiles = profiles;
        this.clock = clock;
    }

    public LiveViewAuthentication authenticate(String token) {
        byte[] digest = digest(token);
        if (digest == null) throw new InvalidBearerTokenException("Invalid setup session");
        Profile p = profiles.findSetupSession(digest, clock.instant())
                .orElseThrow(() -> new InvalidBearerTokenException("Invalid setup session"));
        return new LiveViewAuthentication(new LiveViewPrincipal(p.id(), p.email(), p.fullName(), null,
                p.role(), true, true, null, null, null));
    }

    public static String newToken() {
        return PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(KeyGenerators.secureRandom(32).generateKey());
    }

    public static boolean isSetupToken(String token) {
        return token != null && token.startsWith(PREFIX);
    }

    public static byte[] digest(String token) {
        if (token == null || !FORMAT.matcher(token).matches()) return null;
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
