package app.buildloft.identity.throttle;

import static app.buildloft.identity.throttle.ThrottleTestSupport.randomKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.IdentityProperties.Ceiling;
import app.buildloft.identity.account.Account;
import app.buildloft.identity.support.TestAccounts;
import app.buildloft.identity.throttle.ThrottleTestSupport.SettableClock;
import app.buildloft.jobs.JobMaintenance;
import app.buildloft.support.PostgresTestConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The throttle layers on a real PostgreSQL (FR-ID-070, FR-ID-072 to FR-ID-074, FR-ID-078, FR-ID-174, FR-ID-177;
 * Properties 9, 10 and 17). Window starts come from a clock the test sets, so requests land at exact instants,
 * including exactly on window boundaries. Concurrency is in {@code ThrottleConcurrencyTest}.
 */
@SpringBootTest(properties = "buildloft.jobs.enabled=false")
@Import(PostgresTestConfig.class)
class ThrottleServiceTest {

    /** An hour-aligned start far from the real clock, so no retention run touches these rows. */
    private static final Instant T0 = Instant.parse("2031-03-03T00:00:00Z");

    @Autowired ApplicationContext context;
    @Autowired IdentityProperties identity;
    @Autowired JdbcClient jdbc;
    @Autowired KnownNetworks knownNetworks;
    @Autowired RecoveryGrants grants;
    @Autowired JobMaintenance maintenance;
    @Autowired TransactionTemplate transactions;

    TestAccounts accounts;
    SettableClock clock;
    ThrottleService throttle;

    @BeforeEach
    void clean() {
        accounts = TestAccounts.from(context);
        accounts.deleteAll();
        clock = new SettableClock(T0);
        throttle = ThrottleTestSupport.service(context, identity.throttle(), clock);
    }

    private long events(String type) {
        return jdbc.sql("SELECT count(*) FROM security_event WHERE event_type = :t").param("t", type).query(Long.class).single();
    }

    private static boolean admitted(Runnable call) {
        try {
            call.run();
            return true;
        } catch (RateLimitedException refused) {
            return false;
        }
    }

    // ----- FR-ID-174: the two-window bound (property test) -----

    /**
     * Property 9 (FR-ID-174). For random limits, windows and arrival times, including bursts exactly on, just before
     * and just after window boundaries: (1) no interval of length w (closed) contains more than L admissions; (2) a
     * request with no admission in the 2w before it is admitted, so the bound does not hold by refusing everything.
     * Seeded: a failure names the seed. **Validates: Requirements 8.13**
     */
    @Test
    void noIntervalOfOneWindowEverAdmitsMoreThanTheLimit() {
        long[] windows = {10, 60, 900, 3600};
        long[] boundaryOffsetsNanos = {-1_000_000_000L, -1_000_000L, -1L, 0L, 1L, 1_000_000L};
        int trials = 120;
        int totalArrivals = 0;
        int totalAdmitted = 0;
        double worstShare = 0;
        for (int trial = 0; trial < trials; trial++) {
            long seed = 0x5EED_0000L + trial;
            Random random = new Random(seed);
            int limit = 1 + random.nextInt(8);
            long w = windows[random.nextInt(windows.length)];
            Duration window = Duration.ofSeconds(w);
            ThrottleService svc = ThrottleTestSupport.service(context,
                    ThrottleTestSupport.with(identity.throttle(), Map.of("verifyPerNetwork", new Ceiling(limit, window))), clock);
            byte[] key = randomKey();

            List<Instant> arrivals = new ArrayList<>();
            int groups = 15 + random.nextInt(25);
            for (int g = 0; g < groups; g++) {
                if (random.nextDouble() < 0.4) {
                    Instant boundary = T0.plusSeconds(w * (1 + random.nextInt(4)))
                            .plusNanos(boundaryOffsetsNanos[random.nextInt(boundaryOffsetsNanos.length)]);
                    int burst = 1 + random.nextInt(limit + 2);
                    for (int b = 0; b < burst; b++) {
                        arrivals.add(boundary);
                    }
                } else {
                    arrivals.add(T0.plusNanos((long) (random.nextDouble() * 5 * w * 1_000_000_000L)));
                }
            }
            arrivals.sort(null);

            List<Instant> admittedAt = new ArrayList<>();
            for (Instant t : arrivals) {
                clock.set(t);
                try {
                    svc.admitVerification(key);
                    admittedAt.add(t);
                } catch (RateLimitedException refused) {
                    assertThat(refused.getRetryAfter()).as("seed " + seed).isPositive();
                    Instant from = t.minus(window.multipliedBy(2));
                    assertThat(admittedAt).as("seed %d: refused at %s with no admission in the 2w before", seed, t)
                            .anyMatch(a -> !a.isBefore(from) && !a.isAfter(t));
                }
            }
            for (Instant start : admittedAt) {
                Instant end = start.plus(window);
                long inInterval = admittedAt.stream().filter(a -> !a.isBefore(start) && !a.isAfter(end)).count();
                assertThat(inInterval).as("seed %d, L=%d, w=%ds, interval from %s", seed, limit, w, start)
                        .isLessThanOrEqualTo(limit);
                worstShare = Math.max(worstShare, (double) inInterval / limit);
            }
            totalArrivals += arrivals.size();
            totalAdmitted += admittedAt.size();
        }
        System.out.printf("MEASUREMENT identity subtask 4 two-window property: %d trials, %d arrivals, %d admitted,"
                + " highest admissions in one interval of length w as a share of L: %.2f%n", trials, totalArrivals,
                totalAdmitted, worstShare);
        assertThat(worstShare).as("some trial reached its limit, so the bound was exercised").isEqualTo(1.0);
    }

    @Test
    void aRefusalNamesTheTimeUntilAnIsolatedRetryIsAdmitted() {
        ThrottleService svc = ThrottleTestSupport.service(context,
                ThrottleTestSupport.with(identity.throttle(), Map.of("verifyPerNetwork", new Ceiling(3, Duration.ofMinutes(10)))), clock);
        byte[] key = randomKey();
        clock.set(T0.plusSeconds(590)); // 10 s before the boundary
        for (int i = 0; i < 3; i++) {
            svc.admitVerification(key);
        }
        RateLimitedException refused = catchThrowableOfType(RateLimitedException.class, () -> svc.admitVerification(key));
        assertThat(refused.getStatus().value()).isEqualTo(429);
        assertThat(refused.getCode()).isEqualTo("RATE_LIMITED");
        // The current window holds 3 = L, so the next window still sees them as "previous": two boundaries away.
        assertThat(refused.getRetryAfter()).isEqualTo(Duration.ofSeconds(10 + 600));
        clock.advance(refused.getRetryAfter().minusNanos(1));
        assertThat(admitted(() -> svc.admitVerification(key))).as("just before").isFalse();
        clock.advance(Duration.ofNanos(1));
        assertThat(admitted(() -> svc.admitVerification(key))).as("at the retry-after time").isTrue();
    }

    // ----- no shared row, independent budgets (Property 17) -----

    @Test
    void everyCounterRowBelongsToOneScopeAndOneKey() {
        byte[][] networks = {randomKey(), randomKey(), randomKey()};
        byte[][] addresses = {randomKey(), randomKey(), randomKey()};
        for (byte[] network : networks) {
            for (byte[] address : addresses) {
                throttle.admitResetRequest(network, address);
            }
        }
        List<Map<String, Object>> rows = jdbc.sql("SELECT scope, encode(key, 'hex') AS key, count FROM auth_throttle")
                .query().listOfRows();
        Map<String, Set<String>> keysByScope = rows.stream().collect(Collectors.groupingBy(r -> (String) r.get("scope"),
                Collectors.mapping(r -> (String) r.get("key"), Collectors.toSet())));
        Set<String> networkHex = Set.of(HexFormat.of().formatHex(networks[0]), HexFormat.of().formatHex(networks[1]),
                HexFormat.of().formatHex(networks[2]));
        Set<String> addressHex = Set.of(HexFormat.of().formatHex(addresses[0]), HexFormat.of().formatHex(addresses[1]),
                HexFormat.of().formatHex(addresses[2]));
        assertThat(keysByScope).containsOnlyKeys(ThrottleService.RESET_CLASS_NETWORK, ThrottleService.RESET_ADDRESS);
        assertThat(keysByScope.get(ThrottleService.RESET_CLASS_NETWORK)).isEqualTo(networkHex);
        assertThat(keysByScope.get(ThrottleService.RESET_ADDRESS)).isEqualTo(addressHex);
        assertThat(rows).hasSize(6).allSatisfy(r -> assertThat((Integer) r.get("count")).isEqualTo(3));
    }

    @Test
    void signUpAndResendShareTheVerificationClassCeilingWhileResetKeepsItsOwn() {
        byte[] network = randomKey();
        int admitted = 0;
        for (int i = 0; i < 100; i++) {
            throttle.admitSignup(network, randomKey());
            admitted++;
        }
        clock.advance(Duration.ofMinutes(20));
        for (int i = 0; i < 60; i++) {
            throttle.admitResend(network, randomKey());
            admitted++;
        }
        assertThat(admitted).isEqualTo(160);
        byte[] late = randomKey();
        RateLimitedException refused = catchThrowableOfType(RateLimitedException.class, () -> throttle.admitResend(network, late));
        assertThat(refused.scope()).isEqualTo(ThrottleService.VERIFICATION_CLASS_NETWORK);
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.admitSignup(network, randomKey())).scope())
                .isEqualTo(ThrottleService.VERIFICATION_CLASS_NETWORK);
        // The refused requests were not admitted, so their per-address counts were taken back.
        assertThat(jdbc.sql("SELECT coalesce(sum(count), 0) FROM auth_throttle WHERE scope = 'resend-address' AND key = :k")
                .param("k", late).query(Long.class).single()).isZero();
        // PASSWORD_RESET has its own class ceiling: still open for the same network and the same address.
        throttle.admitResetRequest(network, late);
        assertThat(events("THROTTLED")).as("one event when the class ceiling filled").isEqualTo(1);
    }

    @Test
    void exhaustingOneAddressCeilingLeavesTheOtherProducersOfThatAddressUsable() {
        byte[] network = randomKey();
        byte[] address = randomKey();
        throttle.admitSignup(network, address);
        throttle.admitSignup(network, address);
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.admitSignup(network, address)).scope())
                .isEqualTo(ThrottleService.SIGNUP_ADDRESS);
        throttle.admitResend(network, address);
        throttle.admitResetRequest(network, address);
        // From another network the sign-up ceiling of the address still applies: it protects the mailbox owner.
        assertThat(admitted(() -> throttle.admitSignup(randomKey(), address))).isFalse();
        // A flood against one address does not consume the network's class budget.
        assertThat(jdbc.sql("SELECT count FROM auth_throttle WHERE scope = 'verification-class-network' AND key = :k")
                .param("k", network).query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    void theResetCeilingIsSixtyPerNetworkAndFourPerAddress() {
        byte[] network = randomKey();
        byte[] address = randomKey();
        for (int i = 0; i < 4; i++) {
            throttle.admitResetRequest(network, address);
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.admitResetRequest(network, address)).scope())
                .isEqualTo(ThrottleService.RESET_ADDRESS);
        for (int i = 4; i < 60; i++) {
            throttle.admitResetRequest(network, randomKey());
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.admitResetRequest(network, randomKey())).scope())
                .isEqualTo(ThrottleService.RESET_CLASS_NETWORK);
    }

    // ----- shared network fairness -----

    @Test
    void manyAccountsBehindOneNetworkAreLimitedOnlyByTheNetworkCeilingsNotByEachOther() {
        byte[] college = randomKey();
        List<Account> students = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            students.add(accounts.verified(TestAccounts.uniqueEmail()));
        }
        // One student guesses at their own account until the pair limit stops them.
        byte[] stuckKey = randomKey();
        for (int i = 0; i < 5; i++) {
            LoginAdmission a = throttle.admitLogin(college, stuckKey, students.get(0).id(), null);
            throttle.recordLoginFailure(college, stuckKey, students.get(0).id(), a);
        }
        assertThat(catchThrowableOfType(RateLimitedException.class,
                () -> throttle.admitLogin(college, stuckKey, students.get(0).id(), null)).scope())
                .isEqualTo(ThrottleService.PAIR_FAILURES);
        // Every other student logs in; every seventh (14 of them) mistypes once first.
        int refused = 0;
        for (int i = 1; i < students.size(); i++) {
            Account s = students.get(i);
            byte[] key = randomKey();
            if (i % 7 == 0) {
                LoginAdmission miss = throttle.admitLogin(college, key, s.id(), null);
                throttle.recordLoginFailure(college, key, s.id(), miss);
            }
            try {
                LoginAdmission ok = throttle.admitLogin(college, key, s.id(), null);
                transactions.executeWithoutResult(tx -> throttle.completeLogin(s.id(), college, ok));
            } catch (RateLimitedException e) {
                refused++;
            }
        }
        assertThat(refused).isZero();
        assertThat(knownNetworks.isKnown(students.get(50).id(), college)).isTrue();
    }

    // ----- FR-ID-073, FR-ID-074: protected mode and distributed guessing -----

    /**
     * Property 10 in part (FR-ID-074). Guessing against one account from 300 network keys: after the protected-mode
     * threshold (20 failures per hour over all networks) no attempt from an unknown network reaches a password check,
     * so password verifications for that account stay at the threshold. The owner's known network still logs in under
     * the pair limit, and protected mode ends when its window passes. **Validates: Requirements 8.4, 8.5**
     */
    @Test
    void distributedGuessingIsBoundedAndTheOwnerStillLogsInFromAKnownNetwork() {
        Account owner = accounts.verified(TestAccounts.uniqueEmail());
        byte[] accountKey = randomKey();
        byte[] home = randomKey();
        LoginAdmission first = throttle.admitLogin(home, accountKey, owner.id(), null);
        transactions.executeWithoutResult(tx -> throttle.completeLogin(owner.id(), home, first));

        int verifications = 0;
        int refusedByProtectedMode = 0;
        for (int i = 0; i < 300; i++) {
            clock.set(T0.plusSeconds(i * 10L)); // 300 attempts over 50 minutes, every one from a new network
            byte[] network = randomKey();
            try {
                LoginAdmission a = throttle.admitLogin(network, accountKey, owner.id(), null);
                verifications++; // admitted: the endpoint would now verify the password (wrong)
                throttle.recordLoginFailure(network, accountKey, owner.id(), a);
            } catch (RateLimitedException e) {
                assertThat(e.scope()).isEqualTo(ThrottleService.PROTECTED_MODE);
                refusedByProtectedMode++;
            }
        }
        System.out.printf("MEASUREMENT identity subtask 4 distributed guessing: 300 attempts from 300 networks in 50 min,"
                + " %d password verifications, %d refused by protected mode%n", verifications, refusedByProtectedMode);
        assertThat(verifications).as("bound: the protected-mode threshold").isEqualTo(identity.throttle().protectedMode().limit());
        assertThat(refusedByProtectedMode).isEqualTo(280);
        assertThat(events("PROTECTED_MODE_TRIGGERED")).isEqualTo(1);

        // The unknown address next door is in the same position as any unknown network: it has no known network.
        // The owner, from home, still passes; the pair limit is the only limit there.
        LoginAdmission fromHome = throttle.admitLogin(home, accountKey, owner.id(), null);
        assertThat(fromHome.protectedMode()).isTrue();
        assertThat(fromHome.needsGrant()).isFalse();
        for (int i = 0; i < 5; i++) {
            throttle.recordLoginFailure(home, accountKey, owner.id(), throttle.admitLogin(home, accountKey, owner.id(), null));
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.admitLogin(home, accountKey, owner.id(), null))
                .scope()).isEqualTo(ThrottleService.PAIR_FAILURES);

        // Protected mode ends when its window passes (the failures leave the two-window sum).
        clock.set(T0.plus(Duration.ofHours(2)));
        assertThat(throttle.admitLogin(randomKey(), accountKey, owner.id(), null).protectedMode()).isFalse();
    }

    @Test
    void anUnknownAddressIsCountedAndRefusedExactlyLikeAKnownOne() {
        Account real = accounts.verified(TestAccounts.uniqueEmail());
        byte[] realKey = randomKey();
        byte[] unknownKey = randomKey();
        List<String> realOutcomes = new ArrayList<>();
        List<String> unknownOutcomes = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            byte[] network = randomKey();
            realOutcomes.add(outcome(() -> throttle.recordLoginFailure(network, realKey, real.id(),
                    throttle.admitLogin(network, realKey, real.id(), null))));
            unknownOutcomes.add(outcome(() -> throttle.recordLoginFailure(network, unknownKey, null,
                    throttle.admitLogin(network, unknownKey, null, null))));
        }
        assertThat(unknownOutcomes).isEqualTo(realOutcomes);
        // At the window start with 20 failures in the current window, the next window still counts them: two hours.
        assertThat(realOutcomes.subList(20, 25)).containsOnly("429 protected-mode 7200");
    }

    private static String outcome(Runnable call) {
        try {
            call.run();
            return "admitted";
        } catch (RateLimitedException e) {
            return "429 " + e.scope() + " " + e.retryAfterSeconds();
        }
    }

    @Test
    void aRecoveryGrantPassesProtectedModeOnceFromAnyNetworkButNotThePairOrNetworkLimits() {
        Account owner = accounts.verified(TestAccounts.uniqueEmail());
        byte[] accountKey = randomKey();
        for (int i = 0; i < 20; i++) {
            byte[] n = randomKey();
            throttle.recordLoginFailure(n, accountKey, owner.id(), throttle.admitLogin(n, accountKey, owner.id(), null));
        }
        byte[] phone = randomKey();
        assertThat(admitted(() -> throttle.admitLogin(phone, accountKey, owner.id(), null))).isFalse();
        String grant = transactions.execute(tx -> grants.issue(owner.id(), owner.credentialsVersion()));

        LoginAdmission withGrant = throttle.admitLogin(phone, accountKey, owner.id(), grant);
        assertThat(withGrant.protectedMode()).isTrue();
        assertThat(withGrant.needsGrant()).isTrue();
        assertThat(withGrant.toString()).doesNotContain(grant);
        // A grant for this account does nothing for another account name.
        Account other = accounts.verified(TestAccounts.uniqueEmail());
        byte[] otherKey = randomKey();
        for (int i = 0; i < 20; i++) {
            byte[] n = randomKey();
            throttle.recordLoginFailure(n, otherKey, other.id(), throttle.admitLogin(n, otherKey, other.id(), null));
        }
        assertThat(admitted(() -> throttle.admitLogin(phone, otherKey, other.id(), grant))).isFalse();

        boolean recovered = Boolean.TRUE.equals(transactions.execute(tx -> throttle.completeLogin(owner.id(), phone, withGrant)));
        assertThat(recovered).isTrue();
        assertThat(knownNetworks.isKnown(owner.id(), phone)).as("the recovery network becomes known").isTrue();
        // Used: a second browser presenting the same value on an unknown network is refused again.
        byte[] laptop = randomKey();
        assertThat(admitted(() -> throttle.admitLogin(laptop, accountKey, owner.id(), grant))).isFalse();
        // The phone's network is known now, so it passes without the grant.
        assertThat(throttle.admitLogin(phone, accountKey, owner.id(), null).needsGrant()).isFalse();
    }

    @Test
    void aGrantThatAConcurrentLoginUsedFirstCannotCompleteASecondProtectedModeLogin() {
        Account owner = accounts.verified(TestAccounts.uniqueEmail());
        byte[] accountKey = randomKey();
        for (int i = 0; i < 20; i++) {
            byte[] n = randomKey();
            throttle.recordLoginFailure(n, accountKey, owner.id(), throttle.admitLogin(n, accountKey, owner.id(), null));
        }
        String grant = transactions.execute(tx -> grants.issue(owner.id(), owner.credentialsVersion()));
        byte[] a = randomKey();
        byte[] b = randomKey();
        LoginAdmission first = throttle.admitLogin(a, accountKey, owner.id(), grant);
        LoginAdmission second = throttle.admitLogin(b, accountKey, owner.id(), grant);
        transactions.executeWithoutResult(tx -> throttle.completeLogin(owner.id(), a, first));
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> throttle.completeLogin(owner.id(), b, second)))
                .isInstanceOf(RateLimitedException.class);
        assertThat(knownNetworks.isKnown(owner.id(), b)).as("rolled back").isFalse();
    }

    @Test
    void threeFailedLoginsWithAGrantBurnIt() {
        Account owner = accounts.verified(TestAccounts.uniqueEmail());
        byte[] accountKey = randomKey();
        String grant = transactions.execute(tx -> grants.issue(owner.id(), owner.credentialsVersion()));
        byte[] network = randomKey();
        for (int i = 0; i < 3; i++) {
            LoginAdmission a = throttle.admitLogin(network, accountKey, owner.id(), grant);
            assertThat(a.grantValue()).as("attempt " + i).isNotNull();
            throttle.recordLoginFailure(network, accountKey, owner.id(), a);
        }
        assertThat(grants.isUsable(grant, owner.id())).isFalse();
        assertThat(throttle.admitLogin(network, accountKey, owner.id(), grant).grantValue()).as("burned: no longer presented")
                .isNull();
    }

    @Test
    void theNetworkFailureLimitAndTheLoginAttemptCeilingApplyPerNetwork() {
        ThrottleService svc = ThrottleTestSupport.service(context, ThrottleTestSupport.with(identity.throttle(), Map.of(
                "loginFailuresPerNetwork", new Ceiling(3, Duration.ofMinutes(10)),
                "loginAttemptsPerNetwork", new Ceiling(6, Duration.ofMinutes(10)))), clock);
        byte[] network = randomKey();
        for (int i = 0; i < 3; i++) {
            byte[] key = randomKey();
            svc.recordLoginFailure(network, key, null, svc.admitLogin(network, key, null, null));
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> svc.admitLogin(network, randomKey(), null, null)).scope())
                .isEqualTo(ThrottleService.LOGIN_FAILURES_NETWORK);
        byte[] other = randomKey();
        for (int i = 0; i < 6; i++) {
            svc.admitLogin(other, randomKey(), null, null);
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> svc.admitLogin(other, randomKey(), null, null)).scope())
                .isEqualTo(ThrottleService.LOGIN_NETWORK);
    }

    @Test
    void credentialChangesAreLimitedPerAccountAndVerificationPerNetwork() {
        Account account = accounts.verified(TestAccounts.uniqueEmail());
        for (int i = 0; i < 4; i++) {
            throttle.admitCredentialChange(account.id(), randomKey());
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.admitCredentialChange(account.id(), randomKey()))
                .scope()).isEqualTo(ThrottleService.CREDENTIAL_CHANGES);
        byte[] network = randomKey();
        byte[] accountKey = randomKey();
        for (int i = 0; i < 5; i++) {
            throttle.checkPair(network, accountKey);
            throttle.recordPairFailure(network, accountKey);
        }
        assertThat(catchThrowableOfType(RateLimitedException.class, () -> throttle.checkPair(network, accountKey)).scope())
                .isEqualTo(ThrottleService.PAIR_FAILURES);
    }

    @Test
    void countersRefuseToRunInsideABusinessTransaction() {
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> throttle.admitVerification(randomKey())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("outside any transaction");
        assertThat(jdbc.sql("SELECT count(*) FROM auth_throttle").query(Long.class).single()).isZero();
    }

    // ----- known networks -----

    @Test
    void anAccountKeepsAtMostTenKnownNetworksAndForgetsThemAtACredentialChange() {
        Account account = accounts.verified(TestAccounts.uniqueEmail());
        List<byte[]> networks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            byte[] n = randomKey();
            networks.add(n);
            knownNetworks.recordSuccess(account.id(), n);
            // Distinct, increasing times so "oldest" is well defined.
            jdbc.sql("UPDATE known_network SET last_success_at = now() - make_interval(mins => :m) WHERE network_key = :k")
                    .param("m", 100 - i).param("k", n).update();
        }
        knownNetworks.recordSuccess(account.id(), networks.get(11)); // the trim runs on each success
        assertThat(jdbc.sql("SELECT count(*) FROM known_network WHERE account_id = :a").param("a", account.id())
                .query(Long.class).single()).isEqualTo(10);
        assertThat(knownNetworks.isKnown(account.id(), networks.get(0))).isFalse();
        assertThat(knownNetworks.isKnown(account.id(), networks.get(1))).isFalse();
        assertThat(knownNetworks.isKnown(account.id(), networks.get(2))).isTrue();

        String grant = transactions.execute(tx -> grants.issue(account.id(), account.credentialsVersion()));
        throttle.forgetCredentialsState(account.id());
        assertThat(knownNetworks.isKnown(account.id(), networks.get(11))).isFalse();
        assertThat(grants.isUsable(grant, account.id())).isFalse();
    }

    @Test
    void aNetworkStaysKnownSevenDaysAndRetentionRemovesExpiredOnesInBoundedBatches() {
        Account account = accounts.verified(TestAccounts.uniqueEmail());
        byte[] recent = randomKey();
        byte[] old = randomKey();
        knownNetworks.recordSuccess(account.id(), recent);
        knownNetworks.recordSuccess(account.id(), old);
        jdbc.sql("UPDATE known_network SET last_success_at = now() - interval '7 days 1 minute' WHERE network_key = :k")
                .param("k", old).update();
        assertThat(knownNetworks.isKnown(account.id(), recent)).isTrue();
        assertThat(knownNetworks.isKnown(account.id(), old)).as("older than 7 days, even before cleanup").isFalse();

        // 12,000 expired rows over 1,200 accounts.
        jdbc.sql("""
                INSERT INTO account (email_normalized, email_delivery, unverified_delete_at)
                SELECT 'kn' || g || '@example.test', 'kn' || g || '@example.test', now() + interval '30 days'
                  FROM generate_series(1, 1200) g""").update();
        jdbc.sql("""
                INSERT INTO known_network (account_id, network_key, last_success_at)
                SELECT a.id, sha256(convert_to(a.id::text || '-' || g::text, 'UTF8')), now() - interval '8 days'
                  FROM account a CROSS JOIN generate_series(1, 10) g WHERE a.email_normalized LIKE 'kn%'""").update();
        assertThat(knownNetworks.deleteExpired(5000)).as("one batch is bounded").isEqualTo(5000);
        maintenance.purgeNow();
        assertThat(jdbc.sql("SELECT count(*) FROM known_network").query(Long.class).single()).isEqualTo(1);
        assertThat(knownNetworks.isKnown(account.id(), recent)).isTrue();
    }

    // ----- retention of counters and grants -----

    @Test
    void counterRowsAreKeptTwoOfTheLongestWindowsAndRemovedInBoundedBatches() {
        jdbc.sql("""
                INSERT INTO auth_throttle (scope, key, window_start, count)
                SELECT 'login-network', sha256(convert_to(g::text, 'UTF8')), now() - interval '3 hours', 1
                  FROM generate_series(1, 12000) g""").update();
        jdbc.sql("""
                INSERT INTO auth_throttle (scope, key, window_start, count)
                SELECT 'login-network', sha256(convert_to(g::text, 'UTF8')), now() - interval '90 minutes', 1
                  FROM generate_series(1, 100) g""").update();
        ThrottleRepository repository = context.getBean(ThrottleRepository.class);
        assertThat(repository.deleteStartedBefore(Instant.now().minus(Duration.ofHours(2)), 5000)).isEqualTo(5000);
        maintenance.purgeNow();
        assertThat(jdbc.sql("SELECT count(*) FROM auth_throttle").query(Long.class).single())
                .as("rows younger than two hours stay: they are still a current or previous window").isEqualTo(100);
    }

    @Test
    void expiredGrantsAreRemovedOneDayAfterExpiryInBoundedBatches() {
        Account account = accounts.verified(TestAccounts.uniqueEmail());
        jdbc.sql("""
                INSERT INTO recovery_grant (grant_hash, account_id, credentials_version, created_at, expires_at)
                SELECT sha256(convert_to(g::text, 'UTF8')), :a, 0, now() - interval '2 days', now() - interval '25 hours'
                  FROM generate_series(1, 6000) g""").param("a", account.id()).update();
        jdbc.sql("""
                INSERT INTO recovery_grant (grant_hash, account_id, credentials_version, created_at, expires_at)
                VALUES (sha256('recent'::bytea), :a, 0, now() - interval '2 hours', now() - interval '1 hour')""")
                .param("a", account.id()).update();
        assertThat(grants.deleteExpired(5000)).isEqualTo(5000);
        maintenance.purgeNow();
        assertThat(jdbc.sql("SELECT count(*) FROM recovery_grant").query(Long.class).single())
                .as("expired less than a day ago: kept").isEqualTo(1);
    }
}
