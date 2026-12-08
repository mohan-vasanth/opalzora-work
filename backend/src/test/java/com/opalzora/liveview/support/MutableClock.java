package com.opalzora.liveview.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * TEST ONLY: the application clock with an adjustable offset. Time keeps flowing (it is the real clock plus an offset), so
 * nothing that expects time to pass breaks, but a test can jump forward or to a chosen moment. Only the application's own
 * decisions use it; token signature checks still use the real clock.
 */
public final class MutableClock extends Clock {

    private volatile Duration offset = Duration.ZERO;

    public void reset() {
        offset = Duration.ZERO;
    }

    public void advance(Duration d) {
        offset = offset.plus(d);
    }

    /** Makes "now" equal to {@code target} (and keep flowing from there). */
    public void shiftTo(Instant target) {
        offset = Duration.between(Instant.now(), target);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return Instant.now().plus(offset);
    }
}
