package app.buildloft.identity.throttle;

import static app.buildloft.identity.throttle.ThrottleTestSupport.randomKey;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.IdentityProperties.Ceiling;
import app.buildloft.identity.support.TestAccounts;
import app.buildloft.identity.throttle.ThrottleTestSupport.SettableClock;
import app.buildloft.support.PostgresTestConfig;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Exactness under concurrent requests (FR-ID-078, Property 9) at 10, 25 and 50 simultaneous requests for one key, on
 * a real PostgreSQL with a pool large enough that 50 statements really run at once. Five rounds per size; the first
 * round after context start is reported apart from the later ones. Also measures statement latency, the most sessions
 * waiting on a lock at one time, and deadlocks (from the database's own counter).
 */
@SpringBootTest(properties = {"buildloft.jobs.enabled=false", "spring.datasource.hikari.maximum-pool-size=60",
        "spring.datasource.hikari.minimum-idle=60"})
@Import(PostgresTestConfig.class)
class ThrottleConcurrencyTest {

    private static final int LIMIT = 20;
    private static final int ROUNDS = 5;
    private static final Instant T0 = Instant.parse("2032-05-05T10:00:00Z");

    @Autowired ApplicationContext context;
    @Autowired IdentityProperties identity;
    @Autowired DataSource dataSource;
    @Autowired JdbcClient jdbc;

    ThrottleService throttle;

    @BeforeEach
    void clean() {
        TestAccounts.from(context).deleteAll();
        throttle = ThrottleTestSupport.service(context, ThrottleTestSupport.with(identity.throttle(), Map.of(
                "verifyPerNetwork", new Ceiling(LIMIT, Duration.ofHours(1)),
                "verificationClassPerNetwork", new Ceiling(LIMIT, Duration.ofHours(1)),
                "signupPerAddress", new Ceiling(2, Duration.ofHours(1)))), new SettableClock(T0.plusSeconds(1234)));
    }

    record Burst(int admitted, int refused, int errors, long[] latenciesNanos, int maxLockWaiters) {}

    private Burst burst(int n, Runnable call) throws Exception {
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger admitted = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        long[] latencies = new long[n];
        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger maxWaiters = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(n + 1);
        try {
            Future<?> sampler = pool.submit(() -> {
                try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
                    while (!done.get()) {
                        try (ResultSet rs = s.executeQuery("SELECT count(*) FROM pg_stat_activity"
                                + " WHERE wait_event_type = 'Lock' AND datname = current_database()")) {
                            rs.next();
                            maxWaiters.accumulateAndGet(rs.getInt(1), Math::max);
                        }
                    }
                }
                return null;
            });
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit((Callable<Void>) () -> {
                    ready.countDown();
                    start.await();
                    long t = System.nanoTime();
                    try {
                        call.run();
                        admitted.incrementAndGet();
                    } catch (RateLimitedException e) {
                        refused.incrementAndGet();
                    } catch (RuntimeException e) {
                        errors.incrementAndGet();
                    } finally {
                        latencies[index] = System.nanoTime() - t;
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
            done.set(true);
            sampler.get();
        } finally {
            pool.shutdownNow();
        }
        return new Burst(admitted.get(), refused.get(), errors.get(), latencies, maxWaiters.get());
    }

    private long deadlocks() {
        return jdbc.sql("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()").query(Long.class).single();
    }

    private static double percentile(long[] sortedNanos, double p) {
        int index = (int) Math.ceil(p * sortedNanos.length) - 1;
        return sortedNanos[Math.max(0, index)] / 1_000_000.0;
    }

    private static String summary(List<long[]> rounds) {
        long[] all = rounds.stream().flatMapToLong(Arrays::stream).sorted().toArray();
        return String.format("p50 %.2f, p95 %.2f, max %.2f ms", percentile(all, 0.5), percentile(all, 0.95),
                all[all.length - 1] / 1_000_000.0);
    }

    @Test
    void aCeilingAdmitsExactlyTheLimitUnderConcurrentRequestsWithoutDeadlocks() throws Exception {
        long deadlocksBefore = deadlocks();
        List<String> table = new ArrayList<>();
        table.add("| Requests at once | Limit | Admitted (each of 5 rounds) | Refused | Errors | Latency round 1 | Latency rounds 2-5 | Most lock waiters |");
        for (int n : new int[] {10, 25, 50}) {
            List<Integer> admittedPerRound = new ArrayList<>();
            List<long[]> first = new ArrayList<>();
            List<long[]> later = new ArrayList<>();
            int refused = 0;
            int errors = 0;
            int waiters = 0;
            for (int round = 0; round < ROUNDS; round++) {
                byte[] key = randomKey();
                Burst b = burst(n, () -> throttle.admitVerification(key));
                assertThat(b.errors()).as("n=%d round %d: no unexpected error", n, round).isZero();
                assertThat(b.admitted()).as("n=%d round %d", n, round).isEqualTo(Math.min(LIMIT, n));
                assertThat(b.refused()).isEqualTo(n - Math.min(LIMIT, n));
                assertThat(jdbc.sql("SELECT count FROM auth_throttle WHERE key = :k").param("k", key).query(Integer.class).single())
                        .isEqualTo(Math.min(LIMIT, n));
                admittedPerRound.add(b.admitted());
                (round == 0 ? first : later).add(b.latenciesNanos());
                refused += b.refused();
                errors += b.errors();
                waiters = Math.max(waiters, b.maxLockWaiters());
            }
            table.add("| " + n + " | " + LIMIT + " | " + admittedPerRound + " | " + refused + " | " + errors + " | "
                    + summary(first) + " | " + summary(later) + " | " + waiters + " |");
        }
        long deadlocks = deadlocks() - deadlocksBefore;
        table.forEach(line -> System.out.println("MEASUREMENT identity subtask 4 concurrency " + line));
        System.out.println("MEASUREMENT identity subtask 4 concurrency deadlocks during the bursts: " + deadlocks);
        assertThat(deadlocks).isZero();
    }

    @Test
    void failureCountsAreExactAndRefusedClassAdmissionsGiveBackTheirAddressCount() throws Exception {
        for (int n : new int[] {10, 25, 50}) {
            byte[] network = randomKey();
            byte[] account = randomKey();
            Burst failures = burst(n, () -> throttle.recordPairFailure(network, account));
            assertThat(failures.errors()).isZero();
            assertThat(failures.admitted()).isEqualTo(n);
            assertThat(jdbc.sql("SELECT count FROM auth_throttle WHERE scope = 'pair-failures'"
                    + " AND key = :k").param("k", concat(account, network)).query(Integer.class).single()).as("n=" + n).isEqualTo(n);

            // n sign-ups from one network for n different addresses: the class ceiling admits exactly LIMIT, and every
            // refused request's per-address count is taken back.
            byte[] college = randomKey();
            List<byte[]> addresses = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                addresses.add(randomKey());
            }
            AtomicInteger next = new AtomicInteger();
            Burst signups = burst(n, () -> throttle.admitSignup(college, addresses.get(next.getAndIncrement())));
            assertThat(signups.errors()).isZero();
            assertThat(signups.admitted()).as("n=" + n).isEqualTo(Math.min(LIMIT, n));
            long addressTotal = jdbc.sql("SELECT coalesce(sum(count), 0) FROM auth_throttle WHERE scope = 'signup-address'"
                    + " AND key IN (:keys)").param("keys", addresses).query(Long.class).single();
            assertThat(addressTotal).as("per-address counts equal the admitted requests, n=" + n).isEqualTo(Math.min(LIMIT, n));
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
