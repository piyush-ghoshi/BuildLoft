package app.buildloft.identity.throttle;

import app.buildloft.identity.web.TrustedProxies;
import jakarta.servlet.http.HttpServletRequest;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The two throttle keys (FR-ID-073, FR-ID-076, design "Throttling"). Both are HMAC-SHA256 with the server secret
 * {@code buildloft.identity.network.hash-secret}, so a copy of the database cannot be turned back into addresses or
 * compared with a dictionary without the secret. No raw address is stored or logged.
 *
 * <ul>
 *   <li><b>Network key</b>: of the client address as the servlet request reports it, which is the socket address or,
 *       from a configured proxy only, the forwarded address (subtask 1; malformed forwarded values are refused before
 *       this runs). IPv4 addresses are used whole; IPv6 addresses are reduced to their /64 prefix, because one
 *       subscriber or device usually controls a whole /64; an IPv4-mapped IPv6 address ({@code ::ffff:a.b.c.d}) is
 *       treated as the IPv4 address it carries.
 *   <li><b>Account key</b>: of the normalized email address ({@code AccountEmail.normalize}). It is computed the same
 *       way whether or not the address has an account, so counting reveals nothing about which accounts exist.
 * </ul>
 *
 * <p>Each kind has its own domain-separation prefix, so a network key can never equal an account key. Outside
 * production and staging a missing secret is replaced by a random one created at startup, with a warning; the keys
 * then change on every restart, which only resets the counters. Production and staging refuse to start without a
 * secret of at least 32 bytes ({@code IdentityProductionGuard}).
 */
public final class NetworkKeyResolver {

    /** HMAC-SHA256 output length, as the {@code security_event.network_key} check requires. */
    public static final int KEY_LENGTH = 32;

    private static final Logger log = LoggerFactory.getLogger(NetworkKeyResolver.class);

    private static final byte[] IPV4_PREFIX = "buildloft/network/ipv4\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] IPV6_PREFIX = "buildloft/network/ipv6-64\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ACCOUNT_PREFIX = "buildloft/account/email\0".getBytes(StandardCharsets.US_ASCII);

    private final SecretKeySpec key;

    public NetworkKeyResolver(String configuredSecret) {
        byte[] secret;
        if (configuredSecret == null || configuredSecret.isEmpty()) {
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            log.warn("buildloft.identity.network.hash-secret is not set: using a temporary secret, so identity throttle"
                    + " counters and known networks reset on restart (refused in production and staging)");
        } else {
            secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
        }
        this.key = new SecretKeySpec(secret, "HmacSHA256");
    }

    /** The network key of the request's client address (after the trusted-proxy handling of subtask 1). */
    public byte[] networkKey(HttpServletRequest request) {
        return networkKey(request.getRemoteAddr());
    }

    /**
     * The network key of an IP literal. A socket address may carry an IPv6 zone ({@code fe80::1%eth0}); the zone is
     * dropped. Anything that is not an IPv4 or IPv6 literal is refused (no DNS lookup is ever made).
     */
    public byte[] networkKey(String clientAddress) {
        String literal = clientAddress;
        if (literal != null) {
            int zone = literal.indexOf('%');
            if (zone > 0 && literal.indexOf(':') >= 0) {
                literal = literal.substring(0, zone);
            }
        }
        InetAddress address = TrustedProxies.literal(literal);
        if (address == null) {
            // The value is not echoed: it came from the request.
            throw new IllegalArgumentException("the client address is not an IP literal");
        }
        return networkKey(address);
    }

    public byte[] networkKey(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) {
            if (isIpv4Mapped(bytes)) {
                return hmac(IPV4_PREFIX, Arrays.copyOfRange(bytes, 12, 16));
            }
            return hmac(IPV6_PREFIX, Arrays.copyOf(bytes, 8));
        }
        if (address instanceof Inet4Address) {
            return hmac(IPV4_PREFIX, bytes);
        }
        throw new IllegalArgumentException("unsupported address type");
    }

    /**
     * The account key of a normalized address. The caller normalizes first ({@code AccountEmail.normalize}), so every
     * letter case of one address gives one key; this method does not look the address up.
     */
    public byte[] accountKey(String normalizedEmail) {
        if (normalizedEmail == null || normalizedEmail.isEmpty()) {
            throw new IllegalArgumentException("normalized address required");
        }
        return hmac(ACCOUNT_PREFIX, normalizedEmail.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isIpv4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff;
    }

    private byte[] hmac(byte[] prefix, byte[] value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(prefix);
            return mac.doFinal(value);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
        }
    }

    @Override
    public String toString() {
        return "NetworkKeyResolver[secret=hidden]";
    }
}
