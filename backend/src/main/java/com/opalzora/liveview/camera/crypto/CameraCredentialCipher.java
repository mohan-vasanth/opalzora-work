package com.opalzora.liveview.camera.crypto;

import com.opalzora.liveview.camera.StreamKind;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.springframework.stereotype.Component;

/**
 * Protects a camera's RTSP source (URL with credentials) with AES-256-GCM before it is stored in
 * liveview.camera_sources, and recovers it for the gateway. A fresh random 96-bit nonce is used for every sealing.
 * The camera id and the stream kind are bound to the ciphertext as associated data, so a stored value cannot be moved
 * to another camera or from the sub stream to the main stream. Plaintext is never logged and never part of a message.
 */
@Component
public class CameraCredentialCipher {

    public static final int MAX_PLAINTEXT_BYTES = 2048;

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String CONTEXT = "opalzora.camera-source.v1";

    /** The three values stored per stream: ciphertext (with the GCM tag), nonce, and the key version used. */
    public record Sealed(byte[] ciphertext, byte[] nonce, int keyVersion) {
        @Override
        public String toString() {
            return "Sealed[keyVersion=" + keyVersion + ", bytes=" + ciphertext.length + "]";
        }
    }

    private final CameraKeyring keyring;
    private final SecureRandom random = new SecureRandom();

    public CameraCredentialCipher(CameraKeyring keyring) {
        this.keyring = keyring;
    }

    /** Encrypts with the active key version. */
    public Sealed seal(UUID cameraId, StreamKind kind, String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) throw new IllegalArgumentException("The camera source must not be empty");
        byte[] data = plaintext.getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_PLAINTEXT_BYTES) throw new IllegalArgumentException("The camera source is too long");
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            SecretKey key = keyring.active();
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(context(cameraId, kind));
            return new Sealed(cipher.doFinal(data), nonce, keyring.activeVersion());
        } catch (GeneralSecurityException e) {
            throw new CredentialCryptoException("The camera credential could not be protected");
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    /** Decrypts with the key version recorded when the value was sealed. Any mismatch (data, camera, stream, key) fails. */
    public String open(UUID cameraId, StreamKind kind, Sealed sealed) {
        return open(cameraId, kind, sealed.ciphertext(), sealed.nonce(), sealed.keyVersion());
    }

    public String open(UUID cameraId, StreamKind kind, byte[] ciphertext, byte[] nonce, int keyVersion) {
        if (nonce == null || nonce.length != NONCE_BYTES || ciphertext == null || ciphertext.length <= TAG_BITS / 8) {
            throw new CredentialCryptoException("The camera credential could not be recovered");
        }
        byte[] data = null;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keyring.byVersion(keyVersion), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(context(cameraId, kind));
            data = cipher.doFinal(ciphertext);
            return new String(data, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new CredentialCryptoException("The camera credential could not be recovered");
        } finally {
            if (data != null) Arrays.fill(data, (byte) 0);
        }
    }

    private static byte[] context(UUID cameraId, StreamKind kind) {
        return (CONTEXT + "|" + cameraId + "|" + kind.name()).getBytes(StandardCharsets.UTF_8);
    }
}
