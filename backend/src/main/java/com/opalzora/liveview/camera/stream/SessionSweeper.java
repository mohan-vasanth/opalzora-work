package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.camera.gateway.GatewayAgentService;
import com.opalzora.liveview.camera.media.PathSyncService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Housekeeping for live viewing, every 30 seconds, <b>only when streaming is enabled</b> (the bean does not exist
 * otherwise): ends sessions whose time is up, disconnects revoked viewers whose first kick failed, marks silent gateways
 * (and their cameras) OFFLINE, and every five minutes repairs the media server's paths. Designed for exactly one backend
 * instance; each step is repeatable, so a missed run is harmless.
 */
@Component
@ConditionalOnProperty(name = "liveview.streaming.enabled", havingValue = "true")
public class SessionSweeper {

    private static final Logger log = LoggerFactory.getLogger(SessionSweeper.class);
    private static final Duration RECONCILE_EVERY = Duration.ofMinutes(5);

    private final StreamSessionRepository sessions;
    private final StreamRevocationService revocation;
    private final GatewayAgentService gateways;
    private final PathSyncService paths;
    private final Clock clock;
    private Instant lastReconcile = Instant.EPOCH;

    public SessionSweeper(StreamSessionRepository sessions, StreamRevocationService revocation, GatewayAgentService gateways,
                          PathSyncService paths, Clock clock) {
        this.sessions = sessions;
        this.revocation = revocation;
        this.gateways = gateways;
        this.paths = paths;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        reconcile();
    }

    @Scheduled(fixedDelayString = "${liveview.streaming.sweeper-interval-ms:30000}", initialDelayString = "${liveview.streaming.sweeper-interval-ms:30000}")
    public void tick() {
        run();
        if (clock.instant().isAfter(lastReconcile.plus(RECONCILE_EVERY))) reconcile();
    }

    /** One pass of the cheap steps. Public so tests can run it without waiting for the schedule. */
    public void run() {
        step(() -> sessions.expireDue(clock.instant()));
        step(revocation::kickPending);
        step(gateways::markSilentGatewaysOffline);
    }

    public void reconcile() {
        lastReconcile = clock.instant();
        step(paths::reconcile);
    }

    private void step(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            log.warn("A streaming housekeeping step failed ({})", e.getClass().getSimpleName());
        }
    }
}
