package com.opalzora.liveview.camera.media;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * ICE servers offered to the browser for WebRTC. STUN entries are static. TURN credentials follow coturn's
 * "use-auth-secret" REST scheme: the username is {@code <expiry-epoch-seconds>:<session id>} and the credential is
 * the Base64 HMAC-SHA1 of that username with the shared secret, so every session gets its own short-lived login and the
 * shared secret never leaves the server.
 */
@Service
public class IceServerService {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IceServer(List<String> urls, String username, String credential) {}

    private final MediaProperties.Ice ice;
    private final Clock clock;

    public IceServerService(MediaProperties props, Clock clock) {
        this.ice = props.ice();
        this.clock = clock;
    }

    public List<IceServer> forSession(UUID sessionId) {
        List<IceServer> out = new ArrayList<>();
        if (!ice.stunUrlsOrEmpty().isEmpty()) out.add(new IceServer(ice.stunUrlsOrEmpty(), null, null));
        if (ice.turnConfigured()) {
            long expiry = clock.instant().plus(ice.turnTtl()).getEpochSecond();
            String username = expiry + ":" + sessionId;
            out.add(new IceServer(ice.turnUrlsOrEmpty(), username, credential(ice.turnSecret(), username)));
        }
        return out;
    }

    static String credential(String secret, String username) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("TURN credentials could not be generated");
        }
    }
}
