package com.opalzora.liveview.auth;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Server-side password rules (the frontend shows the same rules as guidance only).
 * 72 bytes is the bcrypt input limit used by Supabase Auth.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_BYTES = 72;

    private PasswordPolicy() {}

    /** @return field errors keyed by request field name; empty when the new password is acceptable. */
    public static Map<String, String> check(String current, String next) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (next == null || next.length() < MIN_LENGTH) {
            errors.put("newPassword", "Use at least " + MIN_LENGTH + " characters.");
        } else if (next.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            errors.put("newPassword", "Use at most " + MAX_BYTES + " characters.");
        } else if (!next.chars().anyMatch(Character::isLetter) || !next.chars().anyMatch(Character::isDigit)) {
            errors.put("newPassword", "Use both letters and numbers.");
        } else if (next.equals(current)) {
            errors.put("newPassword", "Choose a password different from the current one.");
        } else if (next.isBlank() || !next.strip().equals(next)) {
            errors.put("newPassword", "Do not start or end the password with spaces.");
        }
        return errors;
    }
}
