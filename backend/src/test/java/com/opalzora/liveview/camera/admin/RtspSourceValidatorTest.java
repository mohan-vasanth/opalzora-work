package com.opalzora.liveview.camera.admin;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RtspSourceValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "rtsp://192.168.1.64:554/Streaming/Channels/102",
            "rtsp://admin:S3cret%40Pw@192.168.1.64/stream2",
            "rtsps://cam.site.example:322/live",
            "RTSP://10.0.0.5/h264",
            "rtsp://camera.local/stream",
            "rtsp://[2001:db8::10]:554/live",
            "rtsp://203.0.113.9"})
    void acceptsNormalCameraAddresses(String url) {
        assertThat(RtspSourceValidator.problem(url)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://192.168.1.64/stream",
            "ftp://192.168.1.64/stream",
            "192.168.1.64/stream",
            "rtsp://",
            "rtsp:///path",
            "rtsp://192.168.1.64:0/x",
            "rtsp://192.168.1.64:70000/x",
            "rtsp://192.168.1.64/has space",
            "rtsp://192.168.1.64/tab\tchar",
            "rtsp://192.168.1.64/line\nbreak",
            "rtsp://192.168.1.64/café",
            "rtsp://admin:pa ss@192.168.1.64/x",
            "rtsp://999.1.1.1/x"})
    void rejectsMalformedAddresses(String url) {
        assertThat(RtspSourceValidator.problem(url)).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "rtsp://127.0.0.1/x",
            "rtsp://127.8.9.10:554/x",
            "rtsp://0.0.0.0/x",
            "rtsp://169.254.169.254/latest",
            "rtsp://224.0.0.1/x",
            "rtsp://239.255.255.250/x",
            "rtsp://255.255.255.255/x",
            "rtsp://localhost/x",
            "rtsp://LOCALHOST:554/x",
            "rtsp://app.localhost/x",
            "rtsp://[::1]/x",
            "rtsp://[::]/x",
            "rtsp://[fe80::1]/x",
            "rtsp://[ff02::1]/x"})
    void rejectsLoopbackUnspecifiedLinkLocalAndMulticastTargets(String url) {
        assertThat(RtspSourceValidator.problem(url)).contains("cannot be used");
    }

    @Test
    void rejectsEmptyAndOversizedValues() {
        assertThat(RtspSourceValidator.problem(null)).isNotNull();
        assertThat(RtspSourceValidator.problem("")).isNotNull();
        assertThat(RtspSourceValidator.problem("   ")).isNotNull();
        String tooLong = "rtsp://192.168.1.64/" + "a".repeat(RtspSourceValidator.MAX_LENGTH);
        assertThat(RtspSourceValidator.problem(tooLong)).isEqualTo("The address is too long.");
    }

    @Test
    void messagesNeverRepeatTheAddressOrItsPassword() {
        for (String url : new String[] {
                "rtsp://admin:TopSecretPw9@127.0.0.1/x", "http://admin:TopSecretPw9@10.0.0.1/x", "rtsp://admin:Top Secret@10.0.0.1/x",
                "rtsp://admin:TopSecretPw9@10.0.0.1:99999/x", "rtsp://admin:TopSecretPw9@10.0.0.1/é"}) {
            String problem = RtspSourceValidator.problem(url);
            assertThat(problem).isNotNull().doesNotContain("TopSecretPw9").doesNotContain("admin").doesNotContain(url);
        }
    }
}
