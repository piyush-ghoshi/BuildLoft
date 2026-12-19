package app.buildloft.identity.web;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * IP literal handling for the trusted-proxy rule (FR-ID-076, FR-ID-077, DEC-027). Only exact IPv4 dotted-quad or IPv6
 * literals are accepted, checked by syntax alone: no host names (no DNS lookup, no trust that changes when DNS
 * changes), no ranges, wildcards, ports, brackets or IPv6 zone identifiers. {@link InetAddress#getByName} is called
 * only on a value that has already passed the syntax check, for which the JDK parses the literal and never resolves.
 */
public final class TrustedProxies {

    private static final String OCTET = "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern IPV4 = Pattern.compile(OCTET + "(\\." + OCTET + "){3}");
    private static final Pattern HEX_GROUP = Pattern.compile("[0-9A-Fa-f]{1,4}");
    /** The longest IPv6 text form: eight groups of four, or six groups and a dotted quad (45 characters). */
    private static final int MAX_LITERAL_LENGTH = 45;

    private TrustedProxies() {}

    /** The address, or an exception naming the value when it is not an IPv4 or IPv6 literal. For configuration. */
    public static InetAddress parse(String value) {
        InetAddress address = literal(value == null ? null : value.strip());
        if (address == null) {
            throw new IllegalArgumentException("not an IPv4 or IPv6 address literal: '" + value + "'");
        }
        return address;
    }

    /** The address when {@code value} is exactly an IPv4 or IPv6 literal (no surrounding space), otherwise null. */
    public static InetAddress literal(String value) {
        if (!isIpLiteral(value)) {
            return null;
        }
        try {
            return InetAddress.getByName(value);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** True when {@code value} is a dotted-quad IPv4 literal or an IPv6 literal (RFC 4291 text forms, no zone). */
    public static boolean isIpLiteral(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_LITERAL_LENGTH) {
            return false;
        }
        if (value.indexOf(':') < 0) {
            return IPV4.matcher(value).matches();
        }
        return isIpv6Literal(value);
    }

    private static boolean isIpv6Literal(String value) {
        String text = value;
        int lastColon = text.lastIndexOf(':');
        String tail = text.substring(lastColon + 1);
        if (tail.indexOf('.') >= 0) {
            // An embedded IPv4 tail (for example ::ffff:192.0.2.1) stands for the last two groups.
            if (!IPV4.matcher(tail).matches()) {
                return false;
            }
            text = text.substring(0, lastColon + 1) + "0:0";
        }
        int compressed = text.indexOf("::");
        if (compressed < 0) {
            return countGroups(text) == 8;
        }
        if (text.indexOf("::", compressed + 1) >= 0) {
            return false; // more than one "::" (this also refuses ":::")
        }
        int left = countGroups(text.substring(0, compressed));
        int right = countGroups(text.substring(compressed + 2));
        // "::" stands for at least one zero group, so at most seven groups are written out.
        return left >= 0 && right >= 0 && left + right <= 7;
    }

    /** Number of colon-separated hex groups, 0 for an empty part, or -1 when any group is malformed or empty. */
    private static int countGroups(String part) {
        if (part.isEmpty()) {
            return 0;
        }
        String[] groups = part.split(":", -1);
        for (String group : groups) {
            if (!HEX_GROUP.matcher(group).matches()) {
                return -1;
            }
        }
        return groups.length;
    }

    /**
     * Tomcat's internal-proxies value: an anchored regular expression of the exact addresses in the text form Tomcat
     * reports for a socket peer ({@link InetAddress#getHostAddress()}, for example {@code 0:0:0:0:0:0:0:1}). A regular
     * expression rather than CIDR blocks because Tomcat's CIDR matching passes every forwarded value to
     * {@link InetAddress#getByName}, which resolves host names through DNS; a regular expression never resolves.
     */
    public static String toExactPattern(List<String> addresses) {
        return addresses.stream()
                .map(TrustedProxies::parse)
                .map(InetAddress::getHostAddress)
                .distinct()
                .map(Pattern::quote)
                .collect(Collectors.joining("|"));
    }
}
