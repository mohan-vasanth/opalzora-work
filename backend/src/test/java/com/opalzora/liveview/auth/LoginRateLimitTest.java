package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * R5 / F-08 — failed sign-ins from one address must not lock the real user out from another address, while
 * guessing spread over many addresses still hits an account-wide limit.
 * Client addresses are simulated with X-Forwarded-For, which the server trusts only from local proxies
 * (server.forward-headers-strategy=native), exactly as it does behind the production reverse proxy.
 * Test limits: 5 per account per address, 8 per account overall (IntegrationTestBase).
 */
class LoginRateLimitTest extends IntegrationTestBase {

    private static final String VICTIM = "customer.a@opalzora.test";

    private TestHttp.Res loginFrom(String ip, String password) {
        return http().send("POST", "/api/auth/login", Map.of("email", VICTIM, "password", password), Map.of("X-Forwarded-For", ip));
    }

    @Test
    void attackerOnOneAddressCannotLockOutTheRealUserElsewhere() {
        for (int i = 0; i < 5; i++) assertThat(loginFrom("203.0.113.10", "Wrong-Passw0rd-" + i).status()).isEqualTo(401);
        TestHttp.Res attacker = loginFrom("203.0.113.10", "Wrong-Passw0rd-x");
        assertThat(attacker.status()).isEqualTo(429);
        assertThat(attacker.code()).isEqualTo("RATE_LIMITED");

        TestHttp.Res realUser = loginFrom("198.51.100.20", PASSWORD);
        assertThat(realUser.status()).isEqualTo(200);
    }

    @Test
    void guessingSpreadOverManyAddressesStillHitsTheAccountWideLimit() {
        for (int i = 0; i < 8; i++) assertThat(loginFrom("203.0.113." + (20 + i), "Wrong-Passw0rd-" + i).status()).isEqualTo(401);
        TestHttp.Res next = loginFrom("198.51.100.99", PASSWORD);
        assertThat(next.status()).isEqualTo(429);
        assertThat(next.headers().firstValue("Retry-After")).isPresent();
    }
}
