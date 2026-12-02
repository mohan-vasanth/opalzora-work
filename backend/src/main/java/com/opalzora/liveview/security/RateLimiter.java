package com.opalzora.liveview.security;

import com.opalzora.liveview.common.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Fixed-window, in-memory rate limiter for sensitive endpoints (sign-in, refresh, password change).
 * Suitable for a single backend instance; Supabase Auth applies its own limits as a second layer.
 * A multi-instance deployment should move this to a shared store (noted in the Phase 3 report).
 */
@Component
public class RateLimiter {

    private static final int MAX_KEYS = 50_000;

    private record Window(Instant start, int count) {}

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Counts one attempt for {@code key}; throws RATE_LIMITED once more than {@code limit} happen in {@code window}. */
    public void check(String key, int limit, Duration window) {
        Instant now = clock.instant();
        if (windows.size() > MAX_KEYS) windows.entrySet().removeIf(e -> e.getValue().start().plus(window).isBefore(now));
        Window w = windows.compute(key, (k, cur) ->
                cur == null || !cur.start().plus(window).isAfter(now) ? new Window(now, 1) : new Window(cur.start(), cur.count() + 1));
        if (w.count() > limit) {
            long retry = Math.max(1, Duration.between(now, w.start().plus(window)).toSeconds());
            throw ApiException.rateLimited(retry);
        }
    }

    /** Test support and operational reset. */
    public void reset() {
        windows.clear();
    }
}
