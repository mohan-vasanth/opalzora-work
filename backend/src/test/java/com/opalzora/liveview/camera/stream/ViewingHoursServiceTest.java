package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Viewing hours are decided on the server, in the project's own time zone: the window is [start, end). */
class ViewingHoursServiceTest {

    private static final ViewingHours IST = new ViewingHours("09:00", "17:00", "Asia/Kolkata"); // UTC+05:30, no DST

    private static ViewingHoursService at(String utc) {
        return new ViewingHoursService(Clock.fixed(Instant.parse(utc), ZoneOffset.UTC));
    }

    @Test
    void theWindowOpensAtItsStartAndClosesAtItsEnd() {
        assertThat(at("2026-12-03T03:29:59Z").isOpen(IST)).isFalse(); // 08:59:59 IST
        assertThat(at("2026-12-03T03:30:00Z").isOpen(IST)).isTrue();  // 09:00:00 IST, start is inclusive
        assertThat(at("2026-12-03T07:00:00Z").isOpen(IST)).isTrue();  // 12:30 IST
        assertThat(at("2026-12-03T11:29:59Z").isOpen(IST)).isTrue();  // 16:59:59 IST
        assertThat(at("2026-12-03T11:30:00Z").isOpen(IST)).isFalse(); // 17:00:00 IST, end is exclusive
        assertThat(at("2026-12-03T20:00:00Z").isOpen(IST)).isFalse(); // 01:30 next day IST
    }

    @Test
    void theProjectsTimeZoneDecidesNotTheServersAndNotTheBrowsers() {
        // 09:00-17:00 in London, in winter (UTC+0)
        ViewingHours london = new ViewingHours("09:00", "17:00", "Europe/London");
        assertThat(at("2026-12-03T08:59:59Z").isOpen(london)).isFalse();
        assertThat(at("2026-12-03T09:00:00Z").isOpen(london)).isTrue();
        // the same instant is a different local time elsewhere
        assertThat(at("2026-12-03T09:00:00Z").isOpen(IST)).isTrue();   // 14:30 IST
        assertThat(at("2026-12-03T12:00:00Z").isOpen(IST)).isFalse();  // 17:30 IST
        assertThat(at("2026-12-03T12:00:00Z").isOpen(london)).isTrue();
        // a summer date follows daylight saving (UTC+1)
        assertThat(at("2026-07-01T07:59:59Z").isOpen(london)).isFalse();
        assertThat(at("2026-07-01T08:00:00Z").isOpen(london)).isTrue();
    }

    @Test
    void closesAtIsTheEndOfTodaysWindowAndEmptyWhenClosed() {
        assertThat(at("2026-12-03T05:00:00Z").closesAt(IST)).contains(Instant.parse("2026-12-03T11:30:00Z"));
        assertThat(at("2026-12-03T03:30:00Z").closesAt(IST)).contains(Instant.parse("2026-12-03T11:30:00Z"));
        assertThat(at("2026-12-03T11:30:00Z").closesAt(IST)).isEmpty();
        assertThat(at("2026-12-03T00:00:00Z").closesAt(IST)).isEmpty();
        // 23:00 UTC is already the next calendar day in India: closed, and nothing to close
        assertThat(at("2026-12-03T23:00:00Z").closesAt(IST)).isEmpty();
    }

    @Test
    void anExplicitInstantOverridesTheClock() {
        ViewingHoursService service = at("2026-12-03T00:00:00Z"); // closed by the clock
        assertThat(service.isOpen(IST)).isFalse();
        assertThat(service.isOpen(IST, Instant.parse("2026-12-03T06:00:00Z"))).isTrue();
        assertThat(service.closesAt(IST, Instant.parse("2026-12-03T06:00:00Z"))).contains(Instant.parse("2026-12-03T11:30:00Z"));
    }

    @Test
    void invalidTimesOrZonesAreRejectedInsteadOfBeingTreatedAsOpen() {
        ViewingHoursService service = at("2026-12-03T06:00:00Z");
        assertThatThrownBy(() -> service.isOpen(new ViewingHours("09:00", "17:00", "Not/AZone"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.isOpen(new ViewingHours("nine", "17:00", "Asia/Kolkata"))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.isOpen(new ViewingHours("09:00", "17:00", null))).isInstanceOf(RuntimeException.class);
    }
}
