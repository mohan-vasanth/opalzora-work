package com.opalzora.liveview.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ErrorHandlingTest extends IntegrationTestBase {

    @Test
    void malformedJsonGivesAValidationErrorWithoutInternals() {
        TestHttp.Res r = http().send("POST", "/api/auth/login", "{\"email\": ", Map.of());
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.at("error.message")).isEqualTo("The request body is not valid.");
        assertThat(r.raw()).doesNotContain("Exception", "jackson", "at com.", "line:");
    }

    @Test
    void wrongContentTypeIsRejected() {
        TestHttp h = http();
        h.get("/api/auth/csrf");
        TestHttp.Res r = h.raw("POST", "/api/auth/login", "email=a&password=b",
                Map.of("Content-Type", "application/x-www-form-urlencoded", "X-XSRF-TOKEN", h.cookie("XSRF-TOKEN")));
        assertThat(r.status()).isEqualTo(415);
        assertThat(r.json()).containsEntry("success", false);
    }

    @Test
    void unknownApiRouteIsNotFoundInTheEnvelope() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/does-not-exist");
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.code()).isEqualTo("NOT_FOUND");
        assertThat(r.at("requestId")).isNotNull();
        assertThat(r.at("path")).isEqualTo("/api/does-not-exist");
    }

    @Test
    void wrongMethodIsMethodNotAllowed() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/auth/password");
        assertThat(r.status()).isEqualTo(405);
        assertThat(r.code()).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    void invalidQueryParameterIsAValidationError() {
        TestHttp.Res r = signedIn("admin@opalzora.test").get("/api/admin/audit-logs?limit=5000");
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void healthIsPublicAndRevealsNoDetails() {
        TestHttp.Res r = http().get("/actuator/health");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json()).containsEntry("status", "UP").doesNotContainKeys("components", "details");
    }

    @Test
    void requestIdIsEchoedForSupport() {
        TestHttp.Res r = http().send("GET", "/api/auth/me", null, Map.of("X-Request-Id", "support-trace-12345"));
        assertThat(r.headers().firstValue("X-Request-Id")).hasValue("support-trace-12345");
        TestHttp.Res unsafe = http().send("GET", "/api/auth/me", null, Map.of("X-Request-Id", "<script>x</script>"));
        assertThat(unsafe.headers().firstValue("X-Request-Id").orElse("")).doesNotContain("<");
    }
}
