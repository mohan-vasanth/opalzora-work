package com.opalzora.liveview.camera.stream;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Opaque stream and agent tokens: 256 random bits, URL-safe Base64 without padding (43 characters, no colon, because
 * MediaMTX would split a "user:pass" bearer value). Only the SHA-256 hash is ever stored.
 */
@Service
public class StreamTokenService {

    /** A freshly generated token and the hash that is stored for it. */
    public record Token(String value, byte[] hash) {
        @Override
        public String toString() {
            return "Token[<redacted>]";
        }
    }

    private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private final SecureRandom random = new SecureRandom();

    public Token generate() {
        return generate("");
    }

    /** {@code prefix} is a readable marker such as "lvgw_" and is part of the hashed value. */
    public Token generate(String prefix) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String value = prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new Token(value, sha256(value));
    }

    /** Hash of a presented token, or null when it cannot be one (wrong length or characters), so no lookup is made. */
    public byte[] hashIfWellFormed(String presented) {
        return presented != null && FORMAT.matcher(presented).matches() ? sha256(presented) : null;
    }

    public static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
