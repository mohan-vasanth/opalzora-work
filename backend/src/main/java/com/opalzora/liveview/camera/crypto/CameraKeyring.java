package com.opalzora.liveview.camera.crypto;

import com.opalzora.liveview.camera.StreamingProperties;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * The AES-256 keys that protect stored camera credentials, by version. Malformed keys stop the application at
 * start-up (the message never contains key material). A blank key means "not configured".
 */
@Component
public class CameraKeyring {

    static final int KEY_BYTES = 32;

    private final Map<Integer, SecretKey> keys;
    private final int activeVersion;

    public CameraKeyring(StreamingProperties props) {
        Map<Integer, SecretKey> parsed = new TreeMap<>();
        props.cameraKeysOrEmpty().forEach((version, base64) -> {
            if (base64 != null && !base64.isBlank()) parsed.put(version, parse(version, base64.trim()));
        });
        this.keys = Collections.unmodifiableMap(parsed);
        this.activeVersion = props.activeKeyVersion();
    }

    private static SecretKey parse(int version, String base64) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Camera encryption key version " + version + " is not valid base64");
        }
        try {
            if (raw.length != KEY_BYTES) {
                throw new IllegalStateException("Camera encryption key version " + version + " must be exactly " + KEY_BYTES + " bytes (AES-256)");
            }
            return new SecretKeySpec(raw, "AES");
        } finally {
            Arrays.fill(raw, (byte) 0); // SecretKeySpec keeps its own copy
        }
    }

    public boolean hasActiveKey() {
        return keys.containsKey(activeVersion);
    }

    public int activeVersion() {
        return activeVersion;
    }

    SecretKey active() {
        SecretKey key = keys.get(activeVersion);
        if (key == null) throw new IllegalStateException("No camera encryption key is configured for version " + activeVersion);
        return key;
    }

    SecretKey byVersion(int version) {
        SecretKey key = keys.get(version);
        if (key == null) throw new CredentialCryptoException("The camera credential was protected with an unknown key version");
        return key;
    }

    @Override
    public String toString() {
        return "CameraKeyring[activeVersion=" + activeVersion + ", versions=" + keys.keySet() + ", keys=<redacted>]";
    }
}
