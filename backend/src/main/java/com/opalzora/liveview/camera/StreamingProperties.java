package com.opalzora.liveview.camera;

import jakarta.validation.constraints.Min;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the CCTV streaming module. Kept apart from {@code AppProperties} so the module stays isolated.
 * Streaming is OFF unless explicitly enabled; nothing here is needed by the rest of the application.
 *
 * @param enabled          master switch; when true the application refuses to start without the active camera key
 * @param cameraKeys       key version to base64 of 32 random bytes (AES-256). Add a new version to rotate; never delete a
 *                         version that still protects stored credentials. Values come from the secret store.
 * @param activeKeyVersion the version used to encrypt new or changed credentials
 */
@Validated
@ConfigurationProperties(prefix = "liveview.streaming")
public record StreamingProperties(
        @DefaultValue("false") boolean enabled,
        Map<Integer, String> cameraKeys,
        @DefaultValue("1") @Min(1) int activeKeyVersion) {

    public Map<Integer, String> cameraKeysOrEmpty() {
        return cameraKeys == null ? Map.of() : cameraKeys;
    }

    /** Never prints key material. */
    @Override
    public String toString() {
        return "StreamingProperties[enabled=" + enabled + ", activeKeyVersion=" + activeKeyVersion
                + ", cameraKeys=<redacted, " + cameraKeysOrEmpty().size() + " configured>]";
    }
}
