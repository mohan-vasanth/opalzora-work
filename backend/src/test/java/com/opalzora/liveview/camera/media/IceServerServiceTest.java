package com.opalzora.liveview.camera.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.camera.media.IceServerService.IceServer;
import com.opalzora.liveview.support.MediaPropsFixture;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class IceServerServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-04T05:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID SESSION = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    private static IceServerService service(List<String> stun, List<String> turn, String secret) {
        return new IceServerService(MediaPropsFixture.withIce(stun, turn, secret), CLOCK);
    }

    /** The coturn REST scheme, computed here without using the code under test. */
    private static String expectedCredential(String secret, String username) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void withoutAnyConfigurationNoIceServersAreOffered() {
        assertThat(service(List.of(), List.of(), null).forSession(SESSION)).isEmpty();
    }

    @Test
    void stunServersAreOfferedWithoutCredentials() {
        List<IceServer> servers = service(List.of("stun:stun.example.test:3478"), List.of(), null).forSession(SESSION);
        assertThat(servers).hasSize(1);
        assertThat(servers.get(0).urls()).containsExactly("stun:stun.example.test:3478");
        assertThat(servers.get(0).username()).isNull();
        assertThat(servers.get(0).credential()).isNull();
    }

    @Test
    void turnCredentialsFollowTheRestSchemeAndExpireWithTheTtl() throws Exception {
        List<IceServer> servers = service(List.of(), List.of("turns:turn.example.test:443?transport=tcp"), "s3cret-shared").forSession(SESSION);
        assertThat(servers).hasSize(1);
        IceServer turn = servers.get(0);
        long expiry = NOW.plusSeconds(600).getEpochSecond();
        assertThat(turn.username()).isEqualTo(expiry + ":" + SESSION);
        assertThat(turn.credential()).isEqualTo(expectedCredential("s3cret-shared", turn.username()));
        assertThat(turn.urls()).containsExactly("turns:turn.example.test:443?transport=tcp");
    }

    @Test
    void theSharedSecretItselfIsNeverPartOfWhatIsReturned() {
        String secret = "s3cret-shared-never-returned";
        List<IceServer> servers = service(List.of("stun:s.example.test:3478"), List.of("turn:t.example.test:3478"), secret).forSession(SESSION);
        assertThat(servers.toString()).doesNotContain(secret);
        servers.forEach(s -> assertThat(String.valueOf(s.credential())).isNotEqualTo(secret));
    }

    @Test
    void turnUrlsWithoutASecretAreNotOffered() {
        assertThat(service(List.of(), List.of("turn:t.example.test:3478"), null).forSession(SESSION)).isEmpty();
        assertThat(service(List.of(), List.of("turn:t.example.test:3478"), " ").forSession(SESSION)).isEmpty();
    }

    @Test
    void everySessionGetsItsOwnLogin() {
        IceServerService s = service(List.of(), List.of("turn:t.example.test:3478"), "secret");
        IceServer a = s.forSession(UUID.randomUUID()).get(0);
        IceServer b = s.forSession(UUID.randomUUID()).get(0);
        assertThat(a.username()).isNotEqualTo(b.username());
        assertThat(a.credential()).isNotEqualTo(b.credential());
    }

    @Test
    void theRealWorldKnownVectorForHmacSha1IsReproduced() throws Exception {
        // RFC 2202 test case 2: key "Jefe", data "what do ya want for nothing?" → effd...79; checks our primitive is plain HMAC-SHA1
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec("Jefe".getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] digest = mac.doFinal("what do ya want for nothing?".getBytes(StandardCharsets.UTF_8));
        assertThat(java.util.HexFormat.of().formatHex(digest)).isEqualTo("effcdf6ae5eb2fa2d27416d5f184df9c259a7c79");
        assertThat(IceServerService.credential("Jefe", "what do ya want for nothing?")).isEqualTo(Base64.getEncoder().encodeToString(digest));
    }
}
