package app.buildloft.identity.web;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Parses the configured trusted proxies. Only exact IP literals are accepted: no host names (no DNS at startup, no
 * trust that changes when DNS changes), no ranges, no wildcards, so a setting cannot trust every address by accident.
 */
public final class TrustedProxies {

    private static final Pattern IPV4 = Pattern.compile(
            "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");

    private TrustedProxies() {}

    /** The address, or an exception naming the value when it is not an IPv4 or IPv6 literal. */
    public static InetAddress parse(String value) {
        String v = value == null ? "" : value.strip();
        if (!IPV4.matcher(v).matches() && !IPV6.matcher(v).matches()) {
            throw new IllegalArgumentException("not an IPv4 or IPv6 address literal: '" + value + "'");
        }
        try {
            // A literal never triggers a DNS lookup: IPv4 is matched above, and a value with ':' is parsed as IPv6.
            return InetAddress.getByName(v);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("not an IPv4 or IPv6 address literal: '" + value + "'");
        }
    }

    /**
     * Tomcat's internal-proxies value: one exact CIDR block per address (/32 or /128). Tomcat compares parsed
     * addresses, so "::1" also matches the socket form "0:0:0:0:0:0:0:1".
     */
    public static String toCidrList(List<String> addresses) {
        return addresses.stream()
                .map(TrustedProxies::parse)
                .map(a -> a.getHostAddress() + (a instanceof Inet4Address ? "/32" : "/128"))
                .distinct()
                .collect(Collectors.joining(","));
    }
}
