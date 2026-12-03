package com.opalzora.liveview.customer;

import java.security.SecureRandom;

/** Generates one-time temporary passwords: 16 characters, letters and digits, no look-alike characters. */
final class TemporaryPassword {

    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private TemporaryPassword() {}

    static String generate() {
        char[] out = new char[16];
        for (int i = 0; i < out.length; i++) out[i] = pick(i % 4 == 3 ? DIGITS : LETTERS);
        // shuffle so the digit positions are not predictable
        for (int i = out.length - 1; i > 0; i--) {
            int j = RANDOM.nextInt(i + 1);
            char t = out[i];
            out[i] = out[j];
            out[j] = t;
        }
        return new String(out);
    }

    private static char pick(String alphabet) {
        return alphabet.charAt(RANDOM.nextInt(alphabet.length()));
    }
}
