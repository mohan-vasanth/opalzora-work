package com.opalzora.liveview.camera;

import com.opalzora.liveview.camera.crypto.CameraKeyring;
import org.springframework.stereotype.Component;

/** Streaming may only be switched on together with its encryption key; otherwise the application refuses to start. */
@Component
public class StreamingStartupCheck {

    public StreamingStartupCheck(StreamingProperties props, CameraKeyring keyring) {
        if (props.enabled() && !keyring.hasActiveKey()) {
            throw new IllegalStateException("liveview.streaming.enabled=true requires a camera encryption key for version "
                    + props.activeKeyVersion() + " (liveview.streaming.camera-keys)");
        }
    }
}
