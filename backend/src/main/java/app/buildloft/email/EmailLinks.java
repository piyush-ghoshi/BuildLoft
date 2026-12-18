package app.buildloft.email;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Builds absolute links for emails (verification, password reset) from the configured base URL, so no domain
 * is ever written into code or templates (DEC-017). Path segments and query values are percent-encoded; a
 * segment that is empty, is "." or "..", or contains a slash or backslash is refused, so caller input cannot
 * change which page the link points to.
 */
public final class EmailLinks {

    private final String base;

    public EmailLinks(String baseUrl) {
        URI uri = URI.create(baseUrl);
        if (uri.getScheme() == null || !(uri.getScheme().equals("http") || uri.getScheme().equals("https"))
                || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("link base URL must be an absolute http(s) URL without credentials, query or fragment");
        }
        String s = baseUrl;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        this.base = s;
    }

    public String base() {
        return base;
    }

    /** {@code link(Map.of("token", t), "verify", "email")} gives {@code <base>/verify/email?token=...}. */
    public String link(Map<String, String> query, String... pathSegments) {
        StringBuilder sb = new StringBuilder(base);
        for (String segment : pathSegments) {
            if (segment == null || segment.isEmpty() || segment.equals(".") || segment.equals("..")
                    || segment.indexOf('/') >= 0 || segment.indexOf('\\') >= 0) {
                throw new IllegalArgumentException("invalid link path segment");
            }
            sb.append('/').append(encode(segment));
        }
        if (query != null && !query.isEmpty()) {
            StringJoiner joiner = new StringJoiner("&", "?", "");
            new java.util.TreeMap<>(query).forEach((k, v) -> joiner.add(encode(k) + "=" + encode(v)));
            sb.append(joiner);
        }
        return sb.toString();
    }

    private static String encode(String value) {
        StringBuilder sb = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            boolean unreserved = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~';
            if (unreserved) {
                sb.append((char) c);
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }
}