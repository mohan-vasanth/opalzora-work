package com.opalzora.liveview.camera.admin;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Checks the stream address an admin types before it is sealed. Pure syntax checks: nothing is looked up or contacted.
 * The messages describe the problem and never repeat the address, because it can contain a password.
 */
public final class RtspSourceValidator {

    public static final int MAX_LENGTH = 2048;

    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern IPV6_LITERAL = Pattern.compile("^[0-9a-fA-F:.]+$");

    private RtspSourceValidator() {}

    /** @return a message about what is wrong, or null when the address is acceptable */
    public static String problem(String url) {
        if (url == null || url.isBlank()) return "Enter the camera stream address.";
        if (url.length() > MAX_LENGTH) return "The address is too long.";
        for (int i = 0; i < url.length(); i++) {
            char ch = url.charAt(i);
            if (ch <= 0x20 || ch >= 0x7f) return "The address must not contain spaces, control characters or non-ASCII characters.";
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return "The address is not valid. If the password contains special characters, encode them (for example @ as %40).";
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("rtsp") || scheme.equalsIgnoreCase("rtsps"))) {
            return "Start the address with rtsp:// or rtsps://.";
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) return "The address needs a host name or IP address.";
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) return "The port must be between 1 and 65535.";
        if (isBlockedHost(host)) return "This address cannot be used: loopback, unspecified, link-local and multicast addresses are not allowed.";
        return null;
    }

    private static boolean isBlockedHost(String rawHost) {
        String host = rawHost.toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        if (host.equals("localhost") || host.endsWith(".localhost")) return true;

        java.util.regex.Matcher m = IPV4.matcher(host);
        if (m.matches()) {
            int a = Integer.parseInt(m.group(1));
            int b = Integer.parseInt(m.group(2));
            int c = Integer.parseInt(m.group(3));
            int d = Integer.parseInt(m.group(4));
            if (a > 255 || b > 255 || c > 255 || d > 255) return true; // not a real address
            return a == 0 || a == 127 || (a == 169 && b == 254) || (a >= 224 && a <= 239) || (a == 255);
        }
        if (host.contains(":") && IPV6_LITERAL.matcher(host).matches()) {
            try {
                InetAddress address = InetAddress.getByName(host); // a literal is parsed, never resolved
                return address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isMulticastAddress();
            } catch (java.net.UnknownHostException e) {
                return true;
            }
        }
        return false; // a host name: accepted as written, resolved only later by the gateway on the site's own network
    }
}
