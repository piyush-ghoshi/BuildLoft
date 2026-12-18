package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test harness that fires N enqueue calls at the same instant, each in its own transaction on its own
 * connection, against a real PostgreSQL, and reports what the limits really did. It measures; the callers
 * decide what to assert.
 */
final class EmailConcurrencyExperiment {

    /** What one burst did. */
    record Result(int requests, int queued, int throttled, int duplicate, int errors, String firstError,
            long p50Ms, long p95Ms, long maxMs, int maxWaitingLocks, long deadlockDelta, int jobs, int messages) {

        /** {@code allowed} is how many of this burst the limit permits (the limit minus what was already accepted). */
        int overshoot(int allowed) {
            return Math.max(0, queued - allowed);
        }

        String line(String name, int limit, int allowed, int inFlightCap) {
            return String.format("| %s | %d | %s | %d | %d | %d | %d | %d | %d | %d / %d / %d | %d | %d | %s |",
                    name, requests, inFlightCap >= requests ? "n" : String.valueOf(inFlightCap), limit, allowed, queued, throttled,
                    overshoot(allowed), errors, p50Ms, p95Ms, maxMs, maxWaitingLocks, deadlockDelta, firstError == null ? "-" : firstError);
        }
    }

    private final EmailService service;
    private final PlatformTransactionManager transactions;
    private final JdbcClient jdbc;
    private final DataSource dataSource;

    EmailConcurrencyExperiment(EmailService service, PlatformTransactionManager transactions, JdbcClient jdbc, DataSource dataSource) {
        this.service = service;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.dataSource = dataSource;
    }

    void reset() {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
    }

    /** Sequential calls, to bring a counter close to a limit before the burst. */
    void prefill(int n, IntFunction<EmailRequest> requests) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        for (int i = 0; i < n; i++) {
            int index = i;
            tx.execute(s -> service.enqueue(requests.apply(index)));
        }
    }

    Result burst(int n, IntFunction<EmailRequest> requests) throws Exception {
        return burst(n, requests, n);
    }

    /**
     * {@code inFlightCap} limits how many enqueue transactions run at once. Production has at most one per pooled
     * connection (10 by default), so a cap of 10 models the default pool even though the test pool is larger.
     */
    Result burst(int n, IntFunction<EmailRequest> requests, int inFlightCap) throws Exception {
        java.util.concurrent.Semaphore inFlight = new java.util.concurrent.Semaphore(inFlightCap);
        HikariDataSource hikari = (HikariDataSource) dataSource;
        long deadlocksBefore = deadlocks(hikari);
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicInteger maxWaiting = new AtomicInteger();
        Thread sampler = new Thread(() -> sample(hikari, sampling, maxWaiting), "lock-sampler");
        sampler.start();

        ExecutorService pool = Executors.newFixedThreadPool(n);
        CyclicBarrier start = new CyclicBarrier(n);
        List<Callable<Object[]>> calls = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int index = i;
            calls.add(() -> {
                EmailRequest r = requests.apply(index);
                start.await();
                inFlight.acquire();
                long t0 = System.nanoTime();
                try {
                    EnqueueResult result = new TransactionTemplate(transactions).execute(s -> service.enqueue(r));
                    return new Object[] {result.outcome(), (System.nanoTime() - t0) / 1_000_000, null};
                } catch (Exception e) {
                    return new Object[] {null, (System.nanoTime() - t0) / 1_000_000, e.getClass().getSimpleName() + ": " + firstLine(e)};
                } finally {
                    inFlight.release();
                }
            });
        }
        int queued = 0;
        int throttled = 0;
        int duplicate = 0;
        int errors = 0;
        String firstError = null;
        List<Long> latencies = new ArrayList<>();
        try {
            for (Future<Object[]> f : pool.invokeAll(calls)) {
                Object[] r = f.get();
                latencies.add((Long) r[1]);
                if (r[0] == null) {
                    errors++;
                    firstError = firstError == null ? (String) r[2] : firstError;
                } else if (r[0] == EnqueueResult.Outcome.QUEUED) {
                    queued++;
                } else if (r[0] == EnqueueResult.Outcome.DUPLICATE) {
                    duplicate++;
                } else {
                    throttled++;
                }
            }
        } finally {
            pool.shutdownNow();
            sampling.set(false);
            sampler.join();
        }
        Collections.sort(latencies);
        long deadlockDelta = deadlocks(hikari) - deadlocksBefore;
        int jobs = jdbc.sql("SELECT count(*) FROM job").query(Integer.class).single();
        int messages = jdbc.sql("SELECT count(*) FROM email_message").query(Integer.class).single();
        return new Result(n, queued, throttled, duplicate, errors, firstError,
                latencies.get((latencies.size() - 1) / 2), latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(0.95 * latencies.size()) - 1)),
                latencies.get(latencies.size() - 1), maxWaiting.get(), deadlockDelta, jobs, messages);
    }

    private static String firstLine(Exception e) {
        String m = e.getMessage();
        if (m == null) {
            return "";
        }
        int nl = m.indexOf('\n');
        String s = nl < 0 ? m : m.substring(0, nl);
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    /** Own connection (not from the application pool) so the sampler never takes a connection the test needs. */
    private static void sample(HikariDataSource hikari, AtomicBoolean sampling, AtomicInteger max) {
        try (Connection c = DriverManager.getConnection(hikari.getJdbcUrl(), hikari.getUsername(), hikari.getPassword());
                Statement st = c.createStatement()) {
            while (sampling.get()) {
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted")) {
                    rs.next();
                    max.accumulateAndGet(rs.getInt(1), Math::max);
                }
                Thread.sleep(3);
            }
        } catch (Exception e) {
            // Sampling is best effort; a failure only means the contention figure is missing.
        }
    }

    private static long deadlocks(HikariDataSource hikari) throws Exception {
        try (Connection c = DriverManager.getConnection(hikari.getJdbcUrl(), hikari.getUsername(), hikari.getPassword());
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    // ----- request builders (tag: letters and digits only, unique per burst) -----

    static IntFunction<EmailRequest> sameRecipient(String tag) {
        return i -> request(tag + ":" + i, MessageType.VERIFICATION, "victim" + tag + "@example.com");
    }

    static IntFunction<EmailRequest> sameRequesterManyRecipients(String tag, String requester) {
        return i -> request(tag + ":" + i, MessageType.VERIFICATION, tag + "u" + i + "@example.com", requester);
    }

    static IntFunction<EmailRequest> manyRequestersManyRecipients(String tag) {
        return i -> request(tag + ":" + i, MessageType.VERIFICATION, tag + "u" + i + "@example.com", "net-" + tag + i);
    }

    static IntFunction<EmailRequest> sameKeySameRecipient(String tag) {
        return i -> request(tag + ":one", MessageType.VERIFICATION, "same" + tag + "@example.com");
    }

    /** Same key, a different recipient each time: the per-address locks differ, so only the unique key can stop duplicates. */
    static IntFunction<EmailRequest> sameKeyDifferentRecipients(String tag) {
        return i -> request(tag + ":one", MessageType.VERIFICATION, tag + "u" + i + "@example.com");
    }
}