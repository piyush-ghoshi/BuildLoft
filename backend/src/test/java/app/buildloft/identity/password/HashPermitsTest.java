package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.identity.password.PasswordHashingBusyException.Reason;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The hashing permit pool (FR-ID-025): N running, M waiting, wait bounded by W, refusal at once when the queue is
 * full, refusal at W, and a retry-later answer in both cases. Latches make the concurrent cases deterministic.
 */
class HashPermitsTest {

    private static final Duration RETRY = Duration.ofSeconds(5);

    /** Holds a permit until released, and reports when it got it. */
    private static final class Holder implements Runnable {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final HashPermits permits;

        Holder(HashPermits permits) {
            this.permits = permits;
        }

        @Override
        public void run() {
            permits.call(() -> {
                started.countDown();
                await(release);
                return null;
            });
        }
    }

    @Test
    void aFullQueueIsRefusedAtOnceAndAWaiterGetsThePermitWhenOneIsReleased() throws Exception {
        HashPermits permits = new HashPermits(2, 2, Duration.ofSeconds(10), RETRY);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            Holder a = new Holder(permits);
            Holder b = new Holder(permits);
            pool.submit(a);
            pool.submit(b);
            assertThat(a.started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(b.started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(permits.running()).isEqualTo(2);

            Holder c = new Holder(permits);
            Holder d = new Holder(permits);
            Future<?> fc = pool.submit(c);
            Future<?> fd = pool.submit(d);
            waitFor(() -> permits.waiting() == 2);

            long start = System.nanoTime();
            assertThatThrownBy(() -> permits.call(() -> "never runs"))
                    .isInstanceOfSatisfying(PasswordHashingBusyException.class, e -> {
                        assertThat(e.reason()).isEqualTo(Reason.QUEUE_FULL);
                        assertThat(e.getStatus().value()).isEqualTo(503);
                        assertThat(e.getCode()).isEqualTo("TEMPORARILY_BUSY");
                        assertThat(e.retryAfterSeconds()).isEqualTo(5);
                    });
            long refusalMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(refusalMillis).as("refused at once, not after a wait").isLessThan(500);
            assertThat(permits.refusedQueueFull()).isEqualTo(1);

            a.release.countDown();
            assertThat(c.started.await(5, TimeUnit.SECONDS) || d.started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(permits.running()).isEqualTo(2);
            b.release.countDown();
            c.release.countDown();
            d.release.countDown();
            fc.get(5, TimeUnit.SECONDS);
            fd.get(5, TimeUnit.SECONDS);
            assertThat(permits.running()).isZero();
            assertThat(permits.waiting()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aWaitLongerThanTheMaximumIsRefusedAndLeavesTheQueue() throws Exception {
        HashPermits permits = new HashPermits(1, 3, Duration.ofMillis(300), RETRY);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Holder a = new Holder(permits);
            pool.submit(a);
            assertThat(a.started.await(5, TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();
            assertThatThrownBy(() -> permits.call(() -> "never runs"))
                    .isInstanceOfSatisfying(PasswordHashingBusyException.class,
                            e -> assertThat(e.reason()).isEqualTo(Reason.WAIT_TIMEOUT));
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(waited).isBetween(250L, 3_000L);
            assertThat(permits.waiting()).isZero();
            assertThat(permits.refusedTimeout()).isEqualTo(1);
            a.release.countDown();
            assertThat(permits.call(() -> "runs")).isEqualTo("runs");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void zeroWaitingMeansNoQueueAtAll() throws Exception {
        HashPermits permits = new HashPermits(1, 0, Duration.ofSeconds(5), RETRY);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Holder a = new Holder(permits);
            pool.submit(a);
            assertThat(a.started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> permits.call(() -> "x")).isInstanceOfSatisfying(
                    PasswordHashingBusyException.class, e -> assertThat(e.reason()).isEqualTo(Reason.QUEUE_FULL));
            a.release.countDown();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anInterruptedWaiterIsRefusedAndKeepsItsInterruptFlag() throws Exception {
        HashPermits permits = new HashPermits(1, 1, Duration.ofSeconds(30), RETRY);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Holder a = new Holder(permits);
            pool.submit(a);
            assertThat(a.started.await(5, TimeUnit.SECONDS)).isTrue();
            AtomicInteger outcome = new AtomicInteger();
            Thread waiter = new Thread(() -> {
                try {
                    permits.call(() -> "x");
                } catch (PasswordHashingBusyException e) {
                    outcome.set(e.reason() == Reason.INTERRUPTED && Thread.currentThread().isInterrupted() ? 1 : 2);
                }
            });
            waiter.start();
            waitFor(() -> permits.waiting() == 1);
            waiter.interrupt();
            waiter.join(5_000);
            assertThat(outcome.get()).isEqualTo(1);
            assertThat(permits.waiting()).isZero();
            a.release.countDown();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anExceptionInTheWorkReleasesThePermit() {
        HashPermits permits = new HashPermits(1, 0, Duration.ZERO, RETRY);
        assertThatThrownBy(() -> permits.call(() -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(permits.running()).isZero();
        assertThat(permits.call(() -> "next")).isEqualTo("next");
    }

    /**
     * Property 8 (bounded hashing): for random pool sizes and random bursts, at most N tasks run at once, at most M
     * wait, every request either runs or is refused with a retry-later answer, and no request waits much longer than W.
     * Seeded, so a failure is reproducible.
     *
     * <p><b>Validates: Requirements 3.5, 3.6</b>
     */
    @Test
    void randomBurstsNeverExceedTheRunningOrWaitingBounds() throws Exception {
        Random random = new Random(20261219L);
        for (int round = 0; round < 12; round++) {
            int n = 1 + random.nextInt(4);
            int m = random.nextInt(2 * n + 1);
            Duration w = Duration.ofMillis(20 + random.nextInt(120));
            int requests = 8 + random.nextInt(40);
            HashPermits permits = new HashPermits(n, m, w, RETRY);
            AtomicInteger runningNow = new AtomicInteger();
            AtomicInteger maxRunning = new AtomicInteger();
            AtomicInteger maxWaiting = new AtomicInteger();
            AtomicInteger ran = new AtomicInteger();
            AtomicInteger refused = new AtomicInteger();
            AtomicInteger slowRefusals = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(requests);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            long[] workMillis = new long[requests];
            for (int i = 0; i < requests; i++) {
                workMillis[i] = 1 + random.nextInt(60);
            }
            for (int i = 0; i < requests; i++) {
                long work = workMillis[i];
                futures.add(pool.submit(() -> {
                    await(go);
                    long start = System.nanoTime();
                    try {
                        permits.call(() -> {
                            int now = runningNow.incrementAndGet();
                            maxRunning.accumulateAndGet(now, Math::max);
                            maxWaiting.accumulateAndGet(permits.waiting(), Math::max);
                            sleep(work);
                            runningNow.decrementAndGet();
                            return null;
                        });
                        ran.incrementAndGet();
                    } catch (PasswordHashingBusyException e) {
                        refused.incrementAndGet();
                        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                        if (waited > w.toMillis() + 1_000) {
                            slowRefusals.incrementAndGet();
                        }
                    }
                    maxWaiting.accumulateAndGet(permits.waiting(), Math::max);
                }));
            }
            go.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
            pool.shutdown();
            String label = "round " + round + " n=" + n + " m=" + m + " w=" + w.toMillis() + " requests=" + requests;
            assertThat(maxRunning.get()).as(label).isLessThanOrEqualTo(n);
            assertThat(maxWaiting.get()).as(label).isLessThanOrEqualTo(m);
            assertThat(ran.get() + refused.get()).as(label).isEqualTo(requests);
            assertThat(ran.get()).as(label).isGreaterThanOrEqualTo(Math.min(n, requests));
            assertThat(slowRefusals.get()).as(label).isZero();
            assertThat(permits.running()).as(label).isZero();
            assertThat(permits.waiting()).as(label).isZero();
            assertThat(permits.refusedQueueFull() + permits.refusedTimeout()).as(label).isEqualTo(refused.get());
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached in 5 s");
            }
            Thread.sleep(5);
        }
    }
}
