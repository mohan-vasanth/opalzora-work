package com.opalzora.liveview.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-02T10:00:00Z"));
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    @Test
    void blocksAfterTheLimitAndReopensAfterTheWindow() {
        RateLimiter limiter = new RateLimiter(clock);
        for (int i = 0; i < 3; i++) limiter.check("k", 3, Duration.ofMinutes(15));
        assertThatThrownBy(() -> limiter.check("k", 3, Duration.ofMinutes(15)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.code()).isEqualTo(ErrorCode.RATE_LIMITED);
                    assertThat(api.retryAfterSeconds()).isEqualTo(900L);
                });
        limiter.check("other-key", 3, Duration.ofMinutes(15)); // keys are independent

        now.set(now.get().plus(Duration.ofMinutes(15)));
        limiter.check("k", 3, Duration.ofMinutes(15)); // new window
    }
}
