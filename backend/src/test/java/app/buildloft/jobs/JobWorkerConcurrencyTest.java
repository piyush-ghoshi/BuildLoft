package app.buildloft.jobs;

import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.jobs.JobsTestSupport.ScriptedHandler;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** FR-JOB-004, Property 2 and 9, NFR-REL-001 and the throughput floor NFR-PERF-002. */
@JobsIntegrationTest
class JobWorkerConcurrencyTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired JobMetrics metrics;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private void enqueueMany(String type, int count) {
        new TransactionTemplate(transactions).executeWithoutResult(s -> {
            for (int i = 0; i < count; i++) {
                queue.enqueue(new NewJob(type, null, "{}", null, 3));
            }
        });
    }

    private long countStatus(String status) {
        return jdbc.sql("SELECT count(*) FROM job WHERE status = :s").param("s", status).query(Long.class).single();
    }

    @Test
    void eightWorkersRunTwoThousandJobsExactlyOnceAndNeverConcurrentlyWithThemselves() throws Exception {
        int jobs = 2000;
        JobsProperties p = props(8, Duration.ofSeconds(30), Duration.ofSeconds(2));
        ConcurrentHashMap<Long, AtomicInteger> runsPerJob = new ConcurrentHashMap<>();
        ConcurrentHashMap<Long, AtomicInteger> liveRunsPerJob = new ConcurrentHashMap<>();
        AtomicInteger live = new AtomicInteger();
        AtomicInteger maxLive = new AtomicInteger();
        AtomicBoolean overlapped = new AtomicBoolean();
        ScriptedHandler handler = new ScriptedHandler("c.job");
        handler.action.set(c -> {
            int nowLive = live.incrementAndGet();
            maxLive.accumulateAndGet(nowLive, Math::max);
            if (liveRunsPerJob.computeIfAbsent(c.jobId(), k -> new AtomicInteger()).incrementAndGet() > 1) {
                overlapped.set(true);
            }
            runsPerJob.computeIfAbsent(c.jobId(), k -> new AtomicInteger()).incrementAndGet();
            Thread.sleep(1);
            liveRunsPerJob.get(c.jobId()).decrementAndGet();
            live.decrementAndGet();
        });
        JobWorker w = new JobWorker(repo, List.of(handler), p, JobsTestSupport.fastBackoff(p), metrics, List.of());
        enqueueMany("c.job", jobs);

        // Sample the connection pool while the workers run: they hold connections only briefly.
        HikariDataSource hikari = (HikariDataSource) dataSource;
        AtomicInteger maxActiveConnections = new AtomicInteger();
        AtomicBoolean sampling = new AtomicBoolean(true);
        Thread sampler = new Thread(() -> {
            while (sampling.get()) {
                maxActiveConnections.accumulateAndGet(hikari.getHikariPoolMXBean().getActiveConnections(), Math::max);
                try {
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        sampler.start();
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(90), () -> countStatus("SUCCEEDED") == jobs)).isTrue();
        } finally {
            w.stop();
            sampling.set(false);
            sampler.join();
        }

        assertThat(runsPerJob).hasSize(jobs);
        assertThat(runsPerJob.values()).allSatisfy(n -> assertThat(n.get()).isEqualTo(1));
        assertThat(overlapped.get()).as("a job ran concurrently with itself").isFalse();
        assertThat(maxLive.get()).isLessThanOrEqualTo(8);
        assertThat(maxActiveConnections.get())
                .as("workers must not hold database connections while running handlers")
                .isLessThanOrEqualTo(8 + 1);
        assertThat(hikari.getMaximumPoolSize()).isGreaterThanOrEqualTo(8 + 2);
    }

    @Test
    void twoWorkersMeetTheThroughputFloor() throws Exception {
        int jobs = 1000;
        JobsProperties p = props(2, Duration.ofSeconds(30), Duration.ofSeconds(2));
        ScriptedHandler handler = new ScriptedHandler("c.fast");
        JobWorker w = new JobWorker(repo, List.of(handler), p, JobsTestSupport.fastBackoff(p), metrics, List.of());
        enqueueMany("c.fast", jobs);
        long begin = System.nanoTime();
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(60), () -> countStatus("SUCCEEDED") == jobs)).isTrue();
        } finally {
            w.stop();
        }
        double seconds = (System.nanoTime() - begin) / 1e9;
        double perSecond = jobs / seconds;
        System.out.printf("MEASUREMENT NFR-PERF-002: %d trivial jobs, 2 workers, %.2f s, %.0f jobs/s%n", jobs, seconds, perSecond);
        assertThat(perSecond).as("regression floor, not a capacity claim").isGreaterThanOrEqualTo(50);
    }
}