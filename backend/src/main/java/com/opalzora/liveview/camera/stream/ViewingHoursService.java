package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Decides, on the server and in the project's own time zone, whether live viewing is allowed right now.
 * A window is [start, end): it opens at its start time and closes at its end time, on the same calendar day
 * (the database guarantees end &gt; start, so a window never crosses midnight). The browser's clock is never trusted.
 */
@Service
public class ViewingHoursService {

    private final Clock clock;

    public ViewingHoursService(Clock clock) {
        this.clock = clock;
    }

    public boolean isOpen(ViewingHours hours) {
        return isOpen(hours, clock.instant());
    }

    public boolean isOpen(ViewingHours hours, Instant at) {
        ZonedDateTime local = at.atZone(zone(hours));
        LocalTime t = local.toLocalTime();
        return !t.isBefore(LocalTime.parse(hours.start())) && t.isBefore(LocalTime.parse(hours.end()));
    }

    /** The instant today's window closes, or empty when the window is not open at the moment. */
    public Optional<Instant> closesAt(ViewingHours hours) {
        return closesAt(hours, clock.instant());
    }

    public Optional<Instant> closesAt(ViewingHours hours, Instant at) {
        if (!isOpen(hours, at)) return Optional.empty();
        ZoneId zone = zone(hours);
        return Optional.of(ZonedDateTime.of(at.atZone(zone).toLocalDate(), LocalTime.parse(hours.end()), zone).toInstant());
    }

    private static ZoneId zone(ViewingHours hours) {
        try {
            return ZoneId.of(hours.timezone());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid project time zone");
        }
    }
}
