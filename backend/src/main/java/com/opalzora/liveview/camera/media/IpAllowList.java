package com.opalzora.liveview.camera.media;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Matches a client address against a list of exact addresses and CIDR ranges (IPv4 and IPv6). Only literal addresses
 * are accepted, so no name is ever looked up, and anything that does not parse simply does not match (fail closed).
 */
public final class IpAllowList {

    private static final Pattern LITERAL = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private record Range(byte[] network, int bits) {}

    private final List<Range> ranges = new ArrayList<>();

    public IpAllowList(List<String> entries) {
        for (String entry : entries) {
            String e = entry.strip();
            int slash = e.indexOf('/');
            String host = slash < 0 ? e : e.substring(0, slash);
            byte[] bytes = parse(host);
            if (bytes == null) throw new IllegalArgumentException("Invalid address in an allow-list");
            int bits = bytes.length * 8;
            if (slash >= 0) {
                try {
                    bits = Integer.parseInt(e.substring(slash + 1));
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("Invalid network prefix in an allow-list");
                }
                if (bits < 0 || bits > bytes.length * 8) throw new IllegalArgumentException("Invalid network prefix in an allow-list");
            }
            ranges.add(new Range(bytes, bits));
        }
    }

    public boolean isEmpty() {
        return ranges.isEmpty();
    }

    public boolean matches(String address) {
        byte[] candidate = parse(address);
        if (candidate == null) return false;
        for (Range r : ranges) {
            if (r.network().length == candidate.length && sameNetwork(r.network(), candidate, r.bits())) return true;
        }
        return false;
    }

    private static boolean sameNetwork(byte[] a, byte[] b, int bits) {
        int full = bits / 8;
        for (int i = 0; i < full; i++) if (a[i] != b[i]) return false;
        int rest = bits % 8;
        if (rest == 0) return true;
        int mask = (0xFF << (8 - rest)) & 0xFF;
        return (a[full] & mask) == (b[full] & mask);
    }

    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");

    /**
     * IPv4 is parsed here, by hand; only a string containing a colon is handed to the JDK, which treats it as an IPv6
     * literal and never looks anything up. A name, or a number-like string that is not a valid address, parses to null.
     */
    private static byte[] parse(String address) {
        if (address == null) return null;
        String a = address.strip();
        if (!LITERAL.matcher(a).matches()) return null;
        if (!a.contains(":")) {
            java.util.regex.Matcher m = IPV4.matcher(a);
            if (!m.matches()) return null;
            byte[] out = new byte[4];
            for (int i = 0; i < 4; i++) {
                int part = Integer.parseInt(m.group(i + 1));
                if (part > 255) return null;
                out[i] = (byte) part;
            }
            return out;
        }
        try {
            return InetAddress.getByName(a).getAddress(); // contains a colon: an IPv6 literal, parsed and never resolved
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
