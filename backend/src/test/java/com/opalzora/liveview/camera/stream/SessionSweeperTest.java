package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The housekeeping pass: expired sessions, silent gateways, and robustness when the media server is away. */
class SessionSweeperTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    @Test
    void sessionsWhoseTimeIsUpAreEnded() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        grant(a, PROJECT_A1, r.cameraId(), "SUB");
        sweeper.run();
        assertThat(countWhere("select count(*) from liveview.stream_sessions where ended_at is null")).as("not yet").isEqualTo(1);
        advance(Duration.ofMinutes(31));
        sweeper.run();
        assertThat(countWhere("select count(*) from liveview.stream_sessions where ended_at is null")).isZero();
        assertThat(countWhere("select count(*) from liveview.stream_sessions where revoked_at is not null")).as("expiry is not a revocation").isZero();
    }

    @Test
    void aGatewayThatStopsReportingIsMarkedOfflineAndItsReadyCamerasWithIt() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        advance(Duration.ofSeconds(91));
        sweeper.run();
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("OFFLINE");
        assertThat(jdbc.sql("select state::text from liveview.camera_health").query(String.class).single()).isEqualTo("OFFLINE");
        List<Map<String, Object>> events = jdbc.sql("select from_state::text as f, to_state::text as t, detail from liveview.camera_status_events order by id").query().listOfRows();
        assertThat(events).extracting(e -> e.get("t")).containsExactly("READY", "OFFLINE");
        assertThat(events.get(1)).containsEntry("f", "READY").containsEntry("detail", "The gateway stopped reporting.");
        assertThat(status(customerA(), PROJECT_A1, r.cameraId()).at("data.state")).isEqualTo("OFFLINE");

        // it comes back by itself the moment it reports again
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("ONLINE");
        assertThat(status(customerA(), PROJECT_A1, r.cameraId()).at("data.state")).isEqualTo("READY");
    }

    @Test
    void aGatewayThatKeepsReportingIsNeverMarkedOffline() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        advance(Duration.ofSeconds(60));
        heartbeat(r.agentToken(), r.cameraId(), "READY");
        advance(Duration.ofSeconds(60));
        sweeper.run();
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("ONLINE");
        assertThat(jdbc.sql("select state::text from liveview.camera_health").query(String.class).single()).isEqualTo("READY");
    }

    @Test
    void aGatewayThatWasNeverEnrolledIsNotTouched() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11"); // PENDING, never reported
        advance(Duration.ofMinutes(10));
        sweeper.run();
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("PENDING");
        assertThat(r.gatewayId()).isNotBlank();
    }

    @Test
    void aSweepNeverFailsWhileTheMediaServerIsAway() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        MEDIA.setUnavailable(true);
        advance(Duration.ofMinutes(31));
        sweeper.run();
        sweeper.reconcile();
        assertThat(countWhere("select count(*) from liveview.stream_sessions where ended_at is null")).as("the database part still ran").isZero();
    }
}
