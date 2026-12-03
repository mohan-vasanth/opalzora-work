package com.opalzora.liveview.camera.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.camera.StreamKind;
import com.opalzora.liveview.camera.StreamingProperties;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The RTSP credentials stored for a camera are encrypted, bound to their camera and stream, and never leak in errors. */
class CameraCredentialCipherTest {

    private static final String SOURCE = "rtsp://viewer:S3cret-Passw0rd@192.168.1.64:554/Streaming/Channels/102";
    private static final UUID CAMERA = UUID.fromString("20000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_CAMERA = UUID.fromString("20000000-0000-4000-8000-000000000002");

    private final String key1 = newKey();
    private final String key2 = newKey();

    private static String newKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    private static CameraCredentialCipher cipher(int active, Map<Integer, String> keys) {
        return new CameraCredentialCipher(new CameraKeyring(new StreamingProperties(true, keys, active)));
    }

    private CameraCredentialCipher cipher() {
        return cipher(1, Map.of(1, key1));
    }

    @Test
    void sealedValueRoundTripsAndDoesNotContainThePlaintext() {
        CameraCredentialCipher c = cipher();
        CameraCredentialCipher.Sealed sealed = c.seal(CAMERA, StreamKind.SUB, SOURCE);

        assertThat(sealed.keyVersion()).isEqualTo(1);
        assertThat(sealed.nonce()).hasSize(12);
        assertThat(sealed.ciphertext()).hasSize(SOURCE.getBytes(StandardCharsets.UTF_8).length + 16); // + GCM tag
        assertThat(new String(sealed.ciphertext(), StandardCharsets.ISO_8859_1)).doesNotContain("S3cret").doesNotContain("192.168");
        assertThat(c.open(CAMERA, StreamKind.SUB, sealed)).isEqualTo(SOURCE);
        assertThat(sealed.toString()).doesNotContain("S3cret");
    }

    @Test
    void everySealingUsesAFreshNonceAndGivesADifferentCiphertext() {
        CameraCredentialCipher c = cipher();
        Set<String> nonces = new HashSet<>();
        byte[] first = null;
        for (int i = 0; i < 500; i++) {
            CameraCredentialCipher.Sealed s = c.seal(CAMERA, StreamKind.MAIN, SOURCE);
            nonces.add(Base64.getEncoder().encodeToString(s.nonce()));
            if (first == null) first = s.ciphertext();
            else assertThat(s.ciphertext()).isNotEqualTo(first);
        }
        assertThat(nonces).hasSize(500);
    }

    @Test
    void anyChangeToTheStoredValueIsDetected() {
        CameraCredentialCipher c = cipher();
        CameraCredentialCipher.Sealed s = c.seal(CAMERA, StreamKind.SUB, SOURCE);

        byte[] flipped = s.ciphertext().clone();
        flipped[3] ^= 0x01;
        assertThatThrownBy(() -> c.open(CAMERA, StreamKind.SUB, flipped, s.nonce(), 1)).isInstanceOf(CredentialCryptoException.class);

        byte[] badNonce = s.nonce().clone();
        badNonce[0] ^= 0x01;
        assertThatThrownBy(() -> c.open(CAMERA, StreamKind.SUB, s.ciphertext(), badNonce, 1)).isInstanceOf(CredentialCryptoException.class);

        byte[] truncated = java.util.Arrays.copyOf(s.ciphertext(), s.ciphertext().length - 1);
        assertThatThrownBy(() -> c.open(CAMERA, StreamKind.SUB, truncated, s.nonce(), 1)).isInstanceOf(CredentialCryptoException.class);
        assertThatThrownBy(() -> c.open(CAMERA, StreamKind.SUB, new byte[0], s.nonce(), 1)).isInstanceOf(CredentialCryptoException.class);
        assertThatThrownBy(() -> c.open(CAMERA, StreamKind.SUB, s.ciphertext(), new byte[5], 1)).isInstanceOf(CredentialCryptoException.class);
    }

    @Test
    void aStoredValueCannotBeMovedToAnotherCameraOrAnotherStream() {
        CameraCredentialCipher c = cipher();
        CameraCredentialCipher.Sealed s = c.seal(CAMERA, StreamKind.SUB, SOURCE);

        assertThatThrownBy(() -> c.open(OTHER_CAMERA, StreamKind.SUB, s)).isInstanceOf(CredentialCryptoException.class);
        assertThatThrownBy(() -> c.open(CAMERA, StreamKind.MAIN, s)).isInstanceOf(CredentialCryptoException.class);
    }

    @Test
    void keyRotationKeepsOldValuesReadableAndSealsNewOnesWithTheNewKey() {
        CameraCredentialCipher before = cipher(1, Map.of(1, key1));
        CameraCredentialCipher.Sealed old = before.seal(CAMERA, StreamKind.SUB, SOURCE);

        CameraCredentialCipher rotated = cipher(2, Map.of(1, key1, 2, key2));
        assertThat(rotated.open(CAMERA, StreamKind.SUB, old)).isEqualTo(SOURCE);
        assertThat(rotated.seal(CAMERA, StreamKind.SUB, SOURCE).keyVersion()).isEqualTo(2);

        CameraCredentialCipher withoutOldKey = cipher(2, Map.of(2, key2));
        assertThatThrownBy(() -> withoutOldKey.open(CAMERA, StreamKind.SUB, old))
                .isInstanceOf(CredentialCryptoException.class).hasMessageContaining("unknown key version");
    }

    @Test
    void errorsNeverContainTheSecretOrTheKey() {
        CameraCredentialCipher c = cipher();
        CameraCredentialCipher.Sealed s = c.seal(CAMERA, StreamKind.SUB, SOURCE);
        Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> c.open(OTHER_CAMERA, StreamKind.SUB, s));
        assertThat(t).isNotNull();
        assertThat(t.getMessage()).doesNotContain("S3cret").doesNotContain(key1);
        assertThat(t.getCause()).isNull();
    }

    @Test
    void emptyOrOversizedSourcesAreRefused() {
        CameraCredentialCipher c = cipher();
        assertThatThrownBy(() -> c.seal(CAMERA, StreamKind.SUB, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> c.seal(CAMERA, StreamKind.SUB, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> c.seal(CAMERA, StreamKind.SUB, "x".repeat(CameraCredentialCipher.MAX_PLAINTEXT_BYTES + 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(c.open(CAMERA, StreamKind.SUB, c.seal(CAMERA, StreamKind.SUB, "x".repeat(CameraCredentialCipher.MAX_PLAINTEXT_BYTES))))
                .hasSize(CameraCredentialCipher.MAX_PLAINTEXT_BYTES);
    }

    @Test
    void sealingWithoutAnActiveKeyFailsInsteadOfStoringPlaintext() {
        CameraCredentialCipher c = cipher(1, Map.of());
        assertThatThrownBy(() -> c.seal(CAMERA, StreamKind.SUB, SOURCE)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void malformedKeysStopTheApplicationWithoutPrintingTheKey() {
        String notBase64 = "not base64 !!! S3cret";
        assertThatThrownBy(() -> new CameraKeyring(new StreamingProperties(false, Map.of(1, notBase64), 1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("version 1").hasMessageContaining("base64")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("S3cret"));

        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new CameraKeyring(new StreamingProperties(false, Map.of(1, shortKey), 1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32 bytes")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(shortKey));
    }

    @Test
    void blankKeysMeanNotConfiguredAndNothingPrintsKeyMaterial() {
        CameraKeyring none = new CameraKeyring(new StreamingProperties(false, Map.of(1, "  "), 1));
        assertThat(none.hasActiveKey()).isFalse();
        assertThat(new CameraKeyring(new StreamingProperties(false, null, 1)).hasActiveKey()).isFalse();

        StreamingProperties props = new StreamingProperties(true, Map.of(1, key1), 1);
        assertThat(props.toString()).doesNotContain(key1);
        assertThat(new CameraKeyring(props).toString()).doesNotContain(key1).contains("redacted");
        assertThat(new CameraKeyring(props).hasActiveKey()).isTrue();
    }
}
