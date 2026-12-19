package app.buildloft.identity.password;

import app.buildloft.identity.IdentityProperties;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Argon2id password hashing (D-02, FR-ID-024 to FR-ID-026) through Spring Security's {@link Argon2PasswordEncoder}
 * with explicit parameters (the library's own default of 16 MiB is below the approved floor). The password is
 * normalized with NFKC before hashing and before verifying, so the same text typed on two devices gives the same
 * result. Every hash and every verification runs under a {@link HashPermits} permit.
 *
 * <p>Hashing and waiting for a permit must never hold a database connection or a transaction (FR-ID-025, DEC-023):
 * this class has no database access, and it refuses to run on a thread that has an active transaction or a bound
 * connection, so a caller that gets the order wrong fails in tests instead of holding a connection in production.
 *
 * <p>Nothing here logs. The stored hash carries its parameters ({@code $argon2id$v=19$m=...,t=...,p=...$salt$hash}),
 * and {@link #needsRehash} compares them with the configured ones (FR-ID-024).
 */
public final class PasswordHasher {

    private static final Pattern ENCODED = Pattern.compile(
            "\\$argon2(id|i|d)\\$v=(\\d+)\\$m=(\\d+),t=(\\d+),p=(\\d+)\\$([A-Za-z0-9+/]+)\\$([A-Za-z0-9+/]+)");
    private static final int ARGON2_VERSION_13 = 19;

    private final IdentityProperties.Hash settings;
    private final Argon2PasswordEncoder encoder;
    private final HashPermits permits;

    public PasswordHasher(IdentityProperties.Hash settings, HashPermits permits) {
        this.settings = settings;
        this.permits = permits;
        this.encoder = new Argon2PasswordEncoder(settings.saltLength(), settings.hashLength(), settings.parallelism(),
                settings.memoryKib(), settings.iterations());
    }

    /** Hashes the normalized password under a permit. */
    public String hash(String password) {
        requireNoTransaction();
        String normalized = PasswordText.normalize(password);
        return permits.call(() -> encoder.encode(normalized));
    }

    /**
     * Verifies under a permit. A null, malformed or non-Argon2id hash gives false without running the encoder (and
     * without its warning log).
     */
    public boolean matches(String password, String encoded) {
        requireNoTransaction();
        if (password == null || parse(encoded) == null) {
            return false;
        }
        String normalized = PasswordText.normalize(password);
        return permits.call(() -> encoder.matches(normalized, encoded));
    }

    /**
     * True when the stored hash is weaker than the configured parameters (lower memory, fewer iterations, shorter salt
     * or hash, an older Argon2 version or another variant), so the caller should store a new hash after a successful
     * login, outside any transaction. A malformed hash gives false: it never verifies, so there is nothing to upgrade.
     */
    public boolean needsRehash(String encoded) {
        Parsed parsed = parse(encoded);
        if (parsed == null) {
            return false;
        }
        return !parsed.variant.equals("id") || parsed.version < ARGON2_VERSION_13
                || parsed.memoryKib < settings.memoryKib() || parsed.iterations < settings.iterations()
                || parsed.saltBytes < settings.saltLength() || parsed.hashBytes < settings.hashLength();
    }

    public HashPermits permits() {
        return permits;
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.getResourceMap().isEmpty()) {
            throw new IllegalStateException("Password hashing must not run inside a database transaction or while a"
                    + " connection is bound to the thread: hash first, then open the transaction (FR-ID-025)");
        }
    }

    private record Parsed(String variant, int version, long memoryKib, long iterations, int saltBytes, int hashBytes) {}

    private static Parsed parse(String encoded) {
        if (encoded == null || encoded.length() > 512) {
            return null;
        }
        Matcher m = ENCODED.matcher(encoded);
        if (!m.matches()) {
            return null;
        }
        try {
            Base64.Decoder decoder = Base64.getDecoder();
            int salt = decoder.decode(pad(m.group(6))).length;
            int hash = decoder.decode(pad(m.group(7))).length;
            long memory = Long.parseLong(m.group(3));
            long iterations = Long.parseLong(m.group(4));
            long parallelism = Long.parseLong(m.group(5));
            // Stored hashes come from our own database, but absurd costs would make one verification exhaust memory
            // or CPU, so they are treated as malformed. The bounds equal the configuration bounds.
            if (memory < 8 || memory > 1_048_576 || iterations < 1 || iterations > 100 || parallelism < 1
                    || parallelism > 64) {
                return null;
            }
            return new Parsed(m.group(1), Integer.parseInt(m.group(2)), memory, iterations, salt, hash);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String pad(String unpadded) {
        int remainder = unpadded.length() % 4;
        return remainder == 0 ? unpadded : unpadded + "=".repeat(4 - remainder);
    }
}
