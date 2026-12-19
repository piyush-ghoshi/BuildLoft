package app.buildloft.identity.throttle;

import app.buildloft.identity.IdentityProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Recovery grants (FR-ID-175, design "Recovery after reset"). A successful password reset gives the browser that
 * completed it one grant: a random value of 32 bytes from {@link SecureRandom}, sent only as an HttpOnly, Secure,
 * SameSite=Strict cookie and stored only as its SHA-256. The grant is bound to the account and to the credentials
 * version the reset created, expires after {@code buildloft.identity.recovery.ttl} (15 minutes), works for one
 * successful login and is burned after {@code max-failures} (3) failed logins.
 *
 * <p>It answers exactly one question: may this login attempt pass protected mode for this account? The network
 * ceilings and the per-pair failure limit still apply, and no other part of the application reads the cookie: it is
 * not a session and grants no other authority.
 *
 * <p><b>Limit, stated plainly:</b> the binding is to whoever holds the cookie, not to a device. It is not
 * cryptographic device binding: a copied cookie value works from another browser or device until it expires, is used,
 * is burned or is invalidated by a later credential change.
 *
 * <p>The database methods join the caller's transaction when there is one (the reset transaction issues a grant; the
 * login success transaction consumes it). Times come from the database clock. Values are never logged.
 */
public class RecoveryGrants {

    /** Cookie base name; {@code __Host-recovery} when cookies are Secure, {@code recovery} on plain local http. */
    public static final String COOKIE_BASE = "recovery";

    private static final int VALUE_BYTES = 32;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    /** Base64url without padding of 32 bytes. */
    private static final int VALUE_LENGTH = 43;

    private final JdbcClient jdbc;
    private final IdentityProperties.Recovery settings;
    private final IdentityProperties.Cookie cookies;
    private final SecureRandom random = new SecureRandom();

    public RecoveryGrants(JdbcClient jdbc, IdentityProperties.Recovery settings, IdentityProperties.Cookie cookies) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.cookies = cookies;
    }

    /**
     * Creates a grant for the account at the credentials version the reset just set, and returns the cookie value. The
     * value exists only in the returned string and the cookie built from it.
     */
    public String issue(long accountId, long credentialsVersion) {
        byte[] value = new byte[VALUE_BYTES];
        random.nextBytes(value);
        jdbc.sql("""
                        INSERT INTO recovery_grant (grant_hash, account_id, credentials_version, created_at, expires_at)
                        VALUES (:hash, :account, :version, now(), now() + make_interval(secs => :ttl))""")
                .param("hash", sha256(value)).param("account", accountId).param("version", credentialsVersion)
                .param("ttl", (double) settings.ttl().toSeconds())
                .update();
        return ENCODER.encodeToString(value);
    }

    /**
     * True when {@code value} is a live grant for this account: unused, not expired, not burned, and created at the
     * account's current credentials version. Reads only; the login consumes the grant when it succeeds.
     */
    public boolean isUsable(String value, long accountId) {
        Optional<byte[]> hash = hashOf(value);
        if (hash.isEmpty()) {
            return false;
        }
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM recovery_grant g
                                        WHERE g.grant_hash = :hash AND g.account_id = :account
                                          AND g.used_at IS NULL AND g.failures < :max AND g.expires_at > now()
                                          AND g.credentials_version = (SELECT a.credentials_version FROM account a
                                                                        WHERE a.id = g.account_id))""")
                .param("hash", hash.get()).param("account", accountId).param("max", settings.maxFailures())
                .query(Boolean.class).single();
    }

    /**
     * Uses the grant for one successful login. One conditional update decides: of any number of concurrent calls at
     * most one returns true, and none does when the grant is used, expired, burned, for another account, or from an
     * older credentials version than the account's current one.
     */
    public boolean consume(String value, long accountId) {
        Optional<byte[]> hash = hashOf(value);
        if (hash.isEmpty()) {
            return false;
        }
        return jdbc.sql("""
                        UPDATE recovery_grant g SET used_at = now()
                         WHERE g.grant_hash = :hash AND g.account_id = :account
                           AND g.used_at IS NULL AND g.failures < :max AND g.expires_at > now()
                           AND g.credentials_version = (SELECT a.credentials_version FROM account a WHERE a.id = g.account_id)""")
                .param("hash", hash.get()).param("account", accountId).param("max", settings.maxFailures())
                .update() == 1;
    }

    /**
     * Counts a failed login made with the grant. Returns true when this failure burned it (the configured number of
     * failures was reached); a burned grant is never usable again.
     */
    public boolean recordFailure(String value, long accountId) {
        Optional<byte[]> hash = hashOf(value);
        if (hash.isEmpty()) {
            return false;
        }
        return jdbc.sql("""
                        UPDATE recovery_grant SET failures = failures + 1
                         WHERE grant_hash = :hash AND account_id = :account AND used_at IS NULL AND failures < :max
                        RETURNING failures""")
                .param("hash", hash.get()).param("account", accountId).param("max", settings.maxFailures())
                .query(Integer.class).optional()
                .map(failures -> failures >= settings.maxFailures())
                .orElse(false);
    }

    /** Removes every grant of the account (a later reset or a password change, FR-ID-175). */
    public int invalidateAll(long accountId) {
        return jdbc.sql("DELETE FROM recovery_grant WHERE account_id = :account").param("account", accountId).update();
    }

    /** Deletes at most {@code batch} grants that expired more than the retention period ago. */
    public int deleteExpired(int batch) {
        return jdbc.sql("""
                        DELETE FROM recovery_grant
                         WHERE grant_hash = ANY(ARRAY(SELECT grant_hash FROM recovery_grant
                                                       WHERE expires_at < now() - make_interval(secs => :retention)
                                                       LIMIT :batch))""")
                .param("retention", (double) settings.retention().toSeconds()).param("batch", batch).update();
    }

    // ----- cookie -----

    /** {@code __Host-recovery} when cookies are Secure (production), {@code recovery} on plain local http. */
    public String cookieName() {
        return cookies.name(COOKIE_BASE);
    }

    /** The cookie that carries a new grant: HttpOnly, Secure (outside local http), SameSite=Strict, path /, no Domain. */
    public ResponseCookie cookie(String value) {
        return ResponseCookie.from(cookieName(), value)
                .httpOnly(true).secure(cookies.secure()).sameSite("Strict").path("/")
                .maxAge(settings.ttl())
                .build();
    }

    /** Removes the cookie from the browser; sent after the grant was used (or when it no longer works). */
    public ResponseCookie clearingCookie() {
        return ResponseCookie.from(cookieName(), "")
                .httpOnly(true).secure(cookies.secure()).sameSite("Strict").path("/")
                .maxAge(0)
                .build();
    }

    /** The grant value the request carries, when it has the right shape. Only the login flow calls this. */
    public Optional<String> read(HttpServletRequest request) {
        Cookie[] all = request.getCookies();
        if (all == null) {
            return Optional.empty();
        }
        String name = cookieName();
        for (Cookie c : all) {
            if (name.equals(c.getName()) && hashOf(c.getValue()).isPresent()) {
                return Optional.of(c.getValue());
            }
        }
        return Optional.empty();
    }

    /** SHA-256 of the decoded value, or empty when the value is not 32 bytes in base64url. */
    private static Optional<byte[]> hashOf(String value) {
        if (value == null || value.length() != VALUE_LENGTH) {
            return Optional.empty();
        }
        byte[] raw;
        try {
            raw = DECODER.decode(value);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return raw.length == VALUE_BYTES ? Optional.of(sha256(raw)) : Optional.empty();
    }

    private static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
