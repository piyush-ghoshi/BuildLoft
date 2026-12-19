package app.buildloft.identity.throttle;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.IdentityProperties.Ceiling;
import app.buildloft.identity.event.SecurityEventRecorder;
import app.buildloft.identity.event.SecurityEventType;
import app.buildloft.identity.throttle.ThrottleRepository.Counts;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The layered limits of FR-ID-070 (design "Throttling"), as named operations the endpoints of subtasks 7 to 9 call
 * before any password hashing or {@code EmailService.enqueue} (FR-ID-071).
 *
 * <p><b>Counting (FR-ID-174).</b> A ceiling of L per window w uses fixed windows aligned to the epoch and admits a
 * request only while the current window's count plus the previous window's count is below L. Every interval of length
 * w lies within two consecutive windows, and each admission saw their sum below L, so at most L requests are admitted
 * in any interval of length w. Ceilings count admitted requests only, so a refused flood does not extend its own
 * penalty. Failure limits count failures with a plain increment and refuse while the two-window sum has reached L.
 *
 * <p><b>No waiting, no transaction (FR-ID-072).</b> Each counter statement runs on its own in autocommit, never inside
 * a business transaction (the counter methods refuse to run inside one), so a row lock is held for one statement
 * only. A refusal is immediate: {@link RateLimitedException}, 429 with a retry-after of the time until the two-window
 * sum can next drop below the limit. No thread sleeps and no connection is held while a request waits.
 *
 * <p><b>Keys.</b> Network and account keys come from {@link NetworkKeyResolver}; unknown addresses are counted exactly
 * as known ones. Every row belongs to one scope and one key, so no row is shared by all requests (FR-ID-078).
 *
 * <p><b>Events (FR-ID-110).</b> A {@code THROTTLED} event is recorded when a ceiling or failure limit becomes full, and
 * {@code PROTECTED_MODE_TRIGGERED} when the account failures reach the protected-mode threshold; at most one each per
 * key and window, so a flood of refusals does not grow the event table.
 *
 * <p><b>Known limit.</b> Window starts come from the application clock (UTC). A request computed in one window whose
 * statement commits after another request of the same key has already read that window as "previous" can let a
 * boundary interval admit up to the number of such requests in flight beyond L. The email layer's requester caps sit
 * at least 20 % above the network ceilings for that reason (FR-ID-177); within a window counting is exact.
 */
public class ThrottleService {

    static final String VERIFICATION_CLASS_NETWORK = "verification-class-network";
    static final String SIGNUP_ADDRESS = "signup-address";
    static final String RESEND_ADDRESS = "resend-address";
    static final String RESET_CLASS_NETWORK = "reset-class-network";
    static final String RESET_ADDRESS = "reset-address";
    static final String VERIFY_NETWORK = "verify-network";
    static final String LOGIN_NETWORK = "login-network";
    static final String LOGIN_FAILURES_NETWORK = "login-failures-network";
    static final String PAIR_FAILURES = "pair-failures";
    static final String ACCOUNT_FAILURES = "account-failures";
    static final String CREDENTIAL_CHANGES = "credential-changes";
    /** The scope named by a protected-mode refusal (it counts in {@link #ACCOUNT_FAILURES}). */
    static final String PROTECTED_MODE = "protected-mode";

    private final ThrottleRepository repository;
    private final KnownNetworks knownNetworks;
    private final RecoveryGrants grants;
    private final SecurityEventRecorder events;
    private final IdentityProperties.Throttle limits;
    private final Clock clock;

    public ThrottleService(ThrottleRepository repository, KnownNetworks knownNetworks, RecoveryGrants grants,
            SecurityEventRecorder events, IdentityProperties.Throttle limits, Clock clock) {
        this.repository = repository;
        this.knownNetworks = knownNetworks;
        this.grants = grants;
        this.events = events;
        this.limits = limits;
        this.clock = clock;
    }

    // ----- email-class and per-address ceilings (admitted requests only) -----

    /** Sign-up: the per-address sign-up ceiling, then the VERIFICATION class ceiling of the network (FR-ID-177). */
    public void admitSignup(byte[] networkKey, byte[] accountKey) {
        admitAddressThenNetwork(SIGNUP_ADDRESS, accountKey, limits.signupPerAddress(),
                VERIFICATION_CLASS_NETWORK, networkKey, limits.verificationClassPerNetwork());
    }

    /** Verification resend: per address, then the VERIFICATION class ceiling the network shares with sign-up. */
    public void admitResend(byte[] networkKey, byte[] accountKey) {
        admitAddressThenNetwork(RESEND_ADDRESS, accountKey, limits.resendPerAddress(),
                VERIFICATION_CLASS_NETWORK, networkKey, limits.verificationClassPerNetwork());
    }

    /** Reset request: per address, then the PASSWORD_RESET class ceiling of the network. Never refused by protected mode. */
    public void admitResetRequest(byte[] networkKey, byte[] accountKey) {
        admitAddressThenNetwork(RESET_ADDRESS, accountKey, limits.resetPerAddress(),
                RESET_CLASS_NETWORK, networkKey, limits.resetClassPerNetwork());
    }

    /** Verification completion (token plus password): per network key. The pair limit is checked with {@link #checkPair}. */
    public void admitVerification(byte[] networkKey) {
        requireNetworkKey(networkKey);
        admit(VERIFY_NETWORK, networkKey, limits.verifyPerNetwork(), clock.instant(), networkKey);
    }

    /** Password reset completion and password change: per account (the ACCOUNT_NOTICE producers, FR-ID-177). */
    public void admitCredentialChange(long accountId, byte[] networkKey) {
        admit(CREDENTIAL_CHANGES, accountIdKey(accountId), limits.credentialChangesPerAccount(), clock.instant(), networkKey);
    }

    // ----- password checks: login and verification -----

    /** Refuses when the account key and network key together have reached the pair failure limit. */
    public void checkPair(byte[] networkKey, byte[] accountKey) {
        requireNetworkKey(networkKey);
        requireAccountKey(accountKey);
        checkFailures(PAIR_FAILURES, pairKey(accountKey, networkKey), limits.pairFailures(), clock.instant());
    }

    /** Counts a wrong password at verification (pair limit only; verification has no protected mode). */
    public void recordPairFailure(byte[] networkKey, byte[] accountKey) {
        requireNetworkKey(networkKey);
        requireAccountKey(accountKey);
        recordFailure(PAIR_FAILURES, pairKey(accountKey, networkKey), limits.pairFailures(), clock.instant(), networkKey,
                SecurityEventType.THROTTLED, null);
    }

    /**
     * Admits a login attempt or refuses it (FR-ID-070, FR-ID-073, FR-ID-175), in this order: the network failure
     * limit, the pair failure limit, protected mode, then the login attempt ceiling of the network (which counts only
     * attempts that pass the other checks).
     *
     * <p>Protected mode is active while the account key's failures over every network have reached the threshold. An
     * attempt from a network that is not known for the account is then refused unless it presents a usable recovery
     * grant for that account. An unknown address has no account, so no known network and no grant: it is refused the
     * same way an attacker's unknown network is refused for a real account.
     *
     * @param accountId the account the address belongs to, or null for an unknown address
     * @param grantValue the recovery grant cookie value the request carries, or null
     */
    public LoginAdmission admitLogin(byte[] networkKey, byte[] accountKey, Long accountId, String grantValue) {
        requireNetworkKey(networkKey);
        requireAccountKey(accountKey);
        Instant now = clock.instant();
        checkFailures(LOGIN_FAILURES_NETWORK, networkKey, limits.loginFailuresPerNetwork(), now);
        checkFailures(PAIR_FAILURES, pairKey(accountKey, networkKey), limits.pairFailures(), now);

        String usableGrant = accountId != null && grantValue != null && grants.isUsable(grantValue, accountId)
                ? grantValue : null;
        Window accountWindow = window(limits.protectedMode(), now);
        Counts accountFailures = repository.counts(ACCOUNT_FAILURES, accountKey, accountWindow.current, accountWindow.previous);
        boolean protectedMode = accountFailures.sum() >= limits.protectedMode().limit();
        boolean needsGrant = false;
        if (protectedMode) {
            boolean known = accountId != null && knownNetworks.isKnown(accountId, networkKey);
            if (!known) {
                if (usableGrant == null) {
                    throw new RateLimitedException(PROTECTED_MODE,
                            retryAfter(accountFailures, limits.protectedMode(), accountWindow, now));
                }
                needsGrant = true;
            }
        }
        admit(LOGIN_NETWORK, networkKey, limits.loginAttemptsPerNetwork(), now, networkKey);
        return new LoginAdmission(protectedMode, needsGrant, usableGrant);
    }

    /**
     * Counts a failed login: for the network, for the pair, for the account key over every network (protected mode),
     * and for the presented recovery grant, which is burned after the configured number of failures.
     *
     * @param accountId the account, when the address has one; only used for the protected-mode event
     */
    public void recordLoginFailure(byte[] networkKey, byte[] accountKey, Long accountId, LoginAdmission admission) {
        requireNetworkKey(networkKey);
        requireAccountKey(accountKey);
        Instant now = clock.instant();
        recordFailure(LOGIN_FAILURES_NETWORK, networkKey, limits.loginFailuresPerNetwork(), now, networkKey,
                SecurityEventType.THROTTLED, null);
        recordFailure(PAIR_FAILURES, pairKey(accountKey, networkKey), limits.pairFailures(), now, networkKey,
                SecurityEventType.THROTTLED, null);
        recordFailure(ACCOUNT_FAILURES, accountKey, limits.protectedMode(), now, networkKey,
                SecurityEventType.PROTECTED_MODE_TRIGGERED, accountId);
        if (admission != null && admission.grantValue() != null && accountId != null) {
            grants.recordFailure(admission.grantValue(), accountId);
        }
    }

    /**
     * The throttle side of a successful login, inside the caller's success transaction: the network becomes known
     * and a presented recovery grant is consumed. When the attempt passed protected mode only because of the grant and
     * the grant can no longer be consumed (a concurrent login used it first, or a credential change made it stale),
     * the login is refused with {@link RateLimitedException} so the caller's transaction rolls back.
     *
     * @return true when a recovery grant was used (record {@code RECOVERY_LOGIN} and send the clearing cookie)
     */
    public boolean completeLogin(long accountId, byte[] networkKey, LoginAdmission admission) {
        requireNetworkKey(networkKey);
        boolean recovered = false;
        if (admission.grantValue() != null) {
            recovered = grants.consume(admission.grantValue(), accountId);
            if (!recovered && admission.needsGrant()) {
                throw new RateLimitedException(PROTECTED_MODE, limits.protectedMode().window());
            }
        }
        knownNetworks.recordSuccess(accountId, networkKey);
        return recovered;
    }

    /** Forgets the account's known networks and recovery grants (password reset and change, FR-ID-043, FR-ID-175). */
    public void forgetCredentialsState(long accountId) {
        knownNetworks.forgetAll(accountId);
        grants.invalidateAll(accountId);
    }

    // ----- internals -----

    private void admitAddressThenNetwork(String addressScope, byte[] accountKey, Ceiling addressCeiling,
            String classScope, byte[] networkKey, Ceiling classCeiling) {
        requireNetworkKey(networkKey);
        requireAccountKey(accountKey);
        Instant now = clock.instant();
        Window addressWindow = admit(addressScope, accountKey, addressCeiling, now, networkKey);
        try {
            admit(classScope, networkKey, classCeiling, now, networkKey);
        } catch (RateLimitedException refused) {
            // Not admitted after all: the address ceiling counts admitted requests only.
            repository.release(addressScope, accountKey, addressWindow.current);
            throw refused;
        }
    }

    private Window admit(String scope, byte[] key, Ceiling ceiling, Instant now, byte[] eventNetworkKey) {
        requireNoTransaction();
        Window w = window(ceiling, now);
        Optional<Counts> admitted = repository.admit(scope, key, w.current, w.previous, ceiling.limit());
        if (admitted.isEmpty()) {
            Counts counts = repository.counts(scope, key, w.current, w.previous);
            throw new RateLimitedException(scope, retryAfter(counts, ceiling, w, now));
        }
        if (admitted.get().sum() == ceiling.limit()) {
            events.record(SecurityEventType.THROTTLED, null, eventNetworkKey);
        }
        return w;
    }

    private void checkFailures(String scope, byte[] key, Ceiling ceiling, Instant now) {
        requireNoTransaction();
        Window w = window(ceiling, now);
        Counts counts = repository.counts(scope, key, w.current, w.previous);
        if (counts.sum() >= ceiling.limit()) {
            throw new RateLimitedException(scope, retryAfter(counts, ceiling, w, now));
        }
    }

    private void recordFailure(String scope, byte[] key, Ceiling ceiling, Instant now, byte[] eventNetworkKey,
            SecurityEventType reached, Long accountId) {
        requireNoTransaction();
        Window w = window(ceiling, now);
        Counts after = repository.increment(scope, key, w.current, w.previous);
        if (after.sum() == ceiling.limit()) {
            events.record(reached, accountId, eventNetworkKey);
        }
    }

    /**
     * Time until the two-window sum can be below the limit again: at the next window start the current count becomes
     * the previous one, so if it is below the limit the next window admits; otherwise one more window is needed.
     */
    static Duration retryAfter(Counts counts, Ceiling ceiling, Window w, Instant now) {
        Duration untilNext = Duration.between(now, w.next);
        return counts.current() < ceiling.limit() ? untilNext : untilNext.plus(ceiling.window());
    }

    static Window window(Ceiling ceiling, Instant now) {
        long length = ceiling.window().toSeconds();
        long start = Math.floorDiv(now.getEpochSecond(), length) * length;
        return new Window(Instant.ofEpochSecond(start - length), Instant.ofEpochSecond(start),
                Instant.ofEpochSecond(start + length));
    }

    record Window(Instant previous, Instant current, Instant next) {}

    private static byte[] pairKey(byte[] accountKey, byte[] networkKey) {
        return ByteBuffer.allocate(accountKey.length + networkKey.length).put(accountKey).put(networkKey).array();
    }

    private static byte[] accountIdKey(long accountId) {
        return ByteBuffer.allocate(Long.BYTES).putLong(accountId).array();
    }

    private static void requireNetworkKey(byte[] key) {
        if (key == null || key.length != NetworkKeyResolver.KEY_LENGTH) {
            throw new IllegalArgumentException("network key must be " + NetworkKeyResolver.KEY_LENGTH + " bytes");
        }
    }

    private static void requireAccountKey(byte[] key) {
        if (key == null || key.length != NetworkKeyResolver.KEY_LENGTH) {
            throw new IllegalArgumentException("account key must be " + NetworkKeyResolver.KEY_LENGTH + " bytes");
        }
    }

    /** Counters commit on their own (FR-ID-071, FR-ID-072): never inside a business transaction. */
    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("throttle counters must be called outside any transaction");
        }
    }
}
