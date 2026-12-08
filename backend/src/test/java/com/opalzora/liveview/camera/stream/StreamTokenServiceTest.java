package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StreamTokenServiceTest {

    private final StreamTokenService service = new StreamTokenService();

    @Test
    void aTokenIs256RandomBitsInUrlSafeBase64WithoutAColon() {
        StreamTokenService.Token t = service.generate();
        assertThat(t.value()).hasSize(43).matches("^[A-Za-z0-9_-]{43}$").doesNotContain(":");
        assertThat(java.util.Base64.getUrlDecoder().decode(t.value())).hasSize(32);
    }

    @Test
    void tokensDoNotRepeat() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) assertThat(seen.add(service.generate().value())).isTrue();
    }

    @Test
    void onlyTheSha256HashIsKeptAndItMatchesThePresentedToken() throws Exception {
        StreamTokenService.Token t = service.generate();
        byte[] expected = MessageDigest.getInstance("SHA-256").digest(t.value().getBytes(StandardCharsets.UTF_8));
        assertThat(t.hash()).isEqualTo(expected).hasSize(32);
        assertThat(service.hashIfWellFormed(t.value())).isEqualTo(expected);
    }

    @Test
    void aPrefixIsPartOfTheHashedValueButNotOfTheEntropy() {
        StreamTokenService.Token t = service.generate("lvgw_");
        assertThat(t.value()).startsWith("lvgw_").hasSize(48);
        assertThat(t.hash()).isEqualTo(StreamTokenService.sha256(t.value()));
    }

    @Test
    void valuesThatCannotBeATokenAreNeverHashedOrLookedUp() {
        assertThat(service.hashIfWellFormed(null)).isNull();
        assertThat(service.hashIfWellFormed("")).isNull();
        assertThat(service.hashIfWellFormed("short")).isNull();
        assertThat(service.hashIfWellFormed("a".repeat(44))).isNull();
        assertThat(service.hashIfWellFormed("a".repeat(42) + ":")).isNull();
        assertThat(service.hashIfWellFormed("user:" + "a".repeat(38))).isNull();
        assertThat(service.hashIfWellFormed("a".repeat(42) + " ")).isNull();
        assertThat(service.hashIfWellFormed("a".repeat(42) + "/")).isNull();
    }

    @Test
    void theToStringNeverPrintsTheToken() {
        StreamTokenService.Token t = service.generate();
        assertThat(t.toString()).doesNotContain(t.value()).contains("redacted");
    }
}
