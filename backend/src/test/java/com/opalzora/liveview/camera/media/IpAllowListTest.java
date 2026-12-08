package com.opalzora.liveview.camera.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class IpAllowListTest {

    @Test
    void exactAddressesMatchOnlyThemselves() {
        IpAllowList l = new IpAllowList(List.of("127.0.0.1", "::1", "203.0.113.9"));
        assertThat(l.matches("127.0.0.1")).isTrue();
        assertThat(l.matches("::1")).isTrue();
        assertThat(l.matches("203.0.113.9")).isTrue();
        assertThat(l.matches("127.0.0.2")).isFalse();
        assertThat(l.matches("203.0.113.10")).isFalse();
    }

    @Test
    void cidrRangesWorkForIpv4AndIpv6AndOddPrefixLengths() {
        IpAllowList l = new IpAllowList(List.of("10.100.0.0/16", "192.168.4.128/25", "fd00:1234::/32"));
        assertThat(l.matches("10.100.7.20")).isTrue();
        assertThat(l.matches("10.101.0.1")).isFalse();
        assertThat(l.matches("192.168.4.200")).isTrue();
        assertThat(l.matches("192.168.4.100")).isFalse();
        assertThat(l.matches("fd00:1234:5::1")).isTrue();
        assertThat(l.matches("fd00:1235::1")).isFalse();
        assertThat(new IpAllowList(List.of("0.0.0.0/0")).matches("8.8.8.8")).isTrue();
    }

    @Test
    void anIpv4MappedIpv6AddressIsTreatedAsTheIpv4Address() {
        assertThat(new IpAllowList(List.of("127.0.0.1")).matches("::ffff:127.0.0.1")).isTrue();
        assertThat(new IpAllowList(List.of("10.0.0.0/8")).matches("::ffff:10.1.2.3")).isTrue();
    }

    @Test
    void anythingThatIsNotALiteralAddressFailsClosedAndNothingIsResolved() {
        IpAllowList l = new IpAllowList(List.of("127.0.0.1", "10.0.0.0/8"));
        for (String bad : new String[] {null, "", " ", "localhost", "example.com", "127.0.0.1.evil.test", "999.1.1.1", "10.0.0.1/8", "127.0.0.1, 10.0.0.1", "0x7f.0.0.1"}) {
            assertThat(l.matches(bad)).as(String.valueOf(bad)).isFalse();
        }
    }

    @Test
    void invalidListEntriesAreRejectedAtStartUpInsteadOfBeingIgnored() {
        assertThatThrownBy(() -> new IpAllowList(List.of("not-an-address"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IpAllowList(List.of("10.0.0.0/33"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IpAllowList(List.of("10.0.0.0/abc"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IpAllowList(List.of("internal.example"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptyListMatchesNothingAndSaysSo() {
        IpAllowList l = new IpAllowList(List.of());
        assertThat(l.isEmpty()).isTrue();
        assertThat(l.matches("127.0.0.1")).isFalse();
    }
}
