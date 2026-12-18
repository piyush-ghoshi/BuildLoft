package app.buildloft.email;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keyed hashing (HMAC-SHA256) of addresses and requester keys, used only to count messages inside the one-hour
 * throttle window. The secret lives outside the database, so the stored hashes cannot be turned back into
 * addresses or compared with a dictionary by someone who has only a copy of the table. Outside production a
 * missing secret is replaced by a random one created at startup: throttle counters then reset on restart,
 * which is acceptable for development. Production requires a configured secret (EmailProductionGuard).
 */
public final class EmailHasher {

    private static final Logger log = LoggerFactory.getLogger(EmailHasher.class);

    private final SecretKeySpec key;

    public EmailHasher(String configuredSecret) {
        byte[] secret;
        if (configuredSecret == null || configuredSecret.isBlank()) {
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            log.warn("buildloft.email.hash-secret is not set: using a temporary secret, so email throttle counters reset on restart");
        } else {
            secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
        }
        this.key = new SecretKeySpec(secret, "HmacSHA256");
    }

    public byte[] recipient(MessageType type, String normalizedAddress) {
        return hmac("recipient:" + type.name() + ":" + normalizedAddress);
    }

    public byte[] requester(MessageType type, String requesterKey) {
        return hmac("requester:" + type.name() + ":" + requesterKey);
    }

    /** First 8 bytes as a long, for the per-address advisory lock. */
    public static long lockKey(byte[] hash) {
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v = (v << 8) | (hash[i] & 0xff);
        }
        return v;
    }

    private byte[] hmac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
        }
    }
}