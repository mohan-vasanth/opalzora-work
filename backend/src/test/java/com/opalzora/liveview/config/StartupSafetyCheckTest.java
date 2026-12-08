package com.opalzora.liveview.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Only the reverse proxy's exact address may decide the client address; patterns and ranges are refused at start-up. */
class StartupSafetyCheckTest {

    @Test
    void exactProxyAddressesAreAccepted() {
        assertThatCode(() -> StartupSafetyCheck.requireExactProxyAddresses("10\\.0\\.0\\.5")).doesNotThrowAnyException();
        assertThatCode(() -> StartupSafetyCheck.requireExactProxyAddresses("127\\.0\\.0\\.1|::1|0:0:0:0:0:0:0:1")).doesNotThrowAnyException();
        assertThatCode(() -> StartupSafetyCheck.requireExactProxyAddresses("172\\.18\\.0\\.2 | 172\\.18\\.0\\.3")).doesNotThrowAnyException();
        assertThatCode(() -> StartupSafetyCheck.requireExactProxyAddresses("2001:db8::10")).doesNotThrowAnyException();
    }

    @Test
    void patternsRangesAndBlanksAreRefused() {
        for (String bad : new String[] {
                ".*", "10\\..*", "10\\.\\d+\\.\\d+\\.\\d+", "192\\.168\\..*", "172\\.(1[6-9]|2\\d|3[01])\\..*", "10.0.0.0/8", "10\\.0\\.0\\.5|.*",
                "10.0.0.5", "", "  ", "|", "[0-9]+", "localhost"}) {
            assertThatThrownBy(() -> StartupSafetyCheck.requireExactProxyAddresses(bad)).as("'" + bad + "'").isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> StartupSafetyCheck.requireExactProxyAddresses(null)).isInstanceOf(IllegalStateException.class);
    }
}
