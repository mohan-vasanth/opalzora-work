package com.opalzora.liveview.camera;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.camera.crypto.CameraKeyring;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Streaming can only be switched on together with its encryption key; switched off it needs nothing. */
class StreamingStartupCheckTest {

    private static String key() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    private static void check(boolean enabled, Map<Integer, String> keys, int active) {
        StreamingProperties p = new StreamingProperties(enabled, keys, active);
        new StreamingStartupCheck(p, new CameraKeyring(p));
    }

    @Test
    void enabledWithoutTheActiveKeyRefusesToStart() {
        assertThatThrownBy(() -> check(true, Map.of(), 1)).isInstanceOf(IllegalStateException.class).hasMessageContaining("version 1");
        assertThatThrownBy(() -> check(true, Map.of(1, key()), 2)).isInstanceOf(IllegalStateException.class).hasMessageContaining("version 2");
        assertThatThrownBy(() -> check(true, Map.of(1, ""), 1)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void enabledWithTheActiveKeyStarts() {
        assertThatCode(() -> check(true, Map.of(1, key()), 1)).doesNotThrowAnyException();
        assertThatCode(() -> check(true, Map.of(1, key(), 2, key()), 2)).doesNotThrowAnyException();
    }

    @Test
    void disabledNeedsNoKey() {
        assertThatCode(() -> check(false, Map.of(), 1)).doesNotThrowAnyException();
        assertThatCode(() -> check(false, null, 1)).doesNotThrowAnyException();
    }
}
