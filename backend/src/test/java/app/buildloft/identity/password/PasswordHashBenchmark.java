package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.support.PostgresTestConfig;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;

/**
 * Hashing benchmark for FR-ID-027 (design "Benchmark"). The job worker is off, so the connection-pool reading shows
 * only what hashing and the unrelated requests use. Not part of the normal suite: the class name does not end in
 * {@code Test}, so Surefire runs it only when named. Run one JVM per concurrency level so the first round is really
 * cold:
 *
 * <pre>
 * mvnw -B -ntp test -Dtest=PasswordHashBenchmark -Dbuildloft.benchmark.mode=levels -Dbuildloft.benchmark.concurrency=4
 * mvnw -B -ntp test -Dtest=PasswordHashBenchmark -Dbuildloft.benchmark.mode=limit
 *     -Dbuildloft.identity.hash.permits=2 -Dbuildloft.identity.hash.max-waiting=4 -Dbuildloft.identity.hash.max-wait=2s
 * mvnw -B -ntp test -Dtest=PasswordHashBenchmark -Dbuildloft.benchmark.mode=blocklist
 *     -Dbuildloft.benchmark.blocklist=C:/path/to/candidate.txt
 * </pre>
 *
 * The application context enforces the approved Argon2id floor (DEC-027): {@code -Dbuildloft.identity.hash.*} values
 * below it stop startup, and {@code IsolatedWeakHashing} is never used here.
 *
 * <p>Results are printed with the prefix {@code BENCH} and written to {@code target/benchmark/}. The numbers describe the
 * machine they ran on only; record the CPU clock next to them (RISK-016).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "buildloft.jobs.enabled=false")
@Import(PostgresTestConfig.class)
class PasswordHashBenchmark {

    private static final String PASSWORD = "tulip kettle 9q violin harbor";

    @Autowired IdentityProperties identity;
    @Autowired PasswordHasher configuredHasher;
    @Autowired DataSource dataSource;
    @LocalServerPort int port;

    private final List<String> report = new ArrayList<>();

    @Test
    void levels() throws Exception {
        assumeTrue("levels".equals(System.getProperty("buildloft.benchmark.mode")), "benchmark mode levels");
        int c = Integer.parseInt(System.getProperty("buildloft.benchmark.concurrency", "1"));
        requireApprovedParameters();
        PasswordHasher hasher = new PasswordHasher(identity.hash(), new HashPermits(c, 0, Duration.ZERO,
                Duration.ofSeconds(5)));
        HikariDataSource hikari = startedPool(dataSource);
        line("machine availableProcessors=%d maxHeap=%d MiB java=%s", Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() >> 20, System.getProperty("java.version"));
        line("argon2id m=%d KiB t=%d p=%d, concurrency=%d", identity.hash().memoryKib(), identity.hash().iterations(),
                identity.hash().parallelism(), c);

        // Unrelated-request baseline before any hashing (the JVM has served nothing yet, so warm the endpoint first).
        Latencies.warmEndpoint(port, 50);
        Latencies baseline = Latencies.during(port, Duration.ofSeconds(5), null);
        line("unrelated GET /api/v1/features, no hashing: n=%d p50=%.1f p95=%.1f max=%.1f ms", baseline.count(),
                baseline.percentile(50), baseline.percentile(95), baseline.max());

        Phase cold = runRounds(hasher, c, 1, hikari, false);
        line("COLD c=%d first round: per-hash ms %s; wall %.0f ms", c, cold.durationsList(), cold.wallMillis);

        runRounds(hasher, c, Math.max(4, 16 / c), hikari, false);
        int rounds = Math.max(12, (64 + c - 1) / c);
        Phase warm = runRounds(hasher, c, rounds, hikari, true);
        line("WARM c=%d rounds=%d hashes=%d: per-hash p50=%.0f p95=%.0f max=%.0f ms; throughput %.2f hashes/s",
                c, rounds, warm.durations.size(), warm.percentile(50), warm.percentile(95), warm.max(),
                warm.durations.size() * 1000.0 / warm.wallMillis);
        line("WARM c=%d process CPU %.2f cores of %d logical (%.0f %% of the machine); system CPU avg %.0f %%", c,
                warm.processCpuCores, Runtime.getRuntime().availableProcessors(),
                100.0 * warm.processCpuCores / Runtime.getRuntime().availableProcessors(), warm.systemCpuAvg * 100);
        line("WARM c=%d heap used before %d MiB, peak %d MiB (committed peak %d MiB); process private bytes before"
                        + " %d MiB, peak %d MiB; GC %d collections %d ms", c, warm.heapBefore >> 20, warm.heapPeak >> 20,
                warm.heapCommittedPeak >> 20, warm.processBefore >> 20, warm.processPeak >> 20, warm.gcCount,
                warm.gcMillis);
        line("WARM c=%d allocated per hash: %.1f MiB (mean of %d)", c, warm.allocatedPerHash() / 1048576.0,
                warm.allocated.size());
        line("WARM c=%d database connections active, max during hashing: %d", c, warm.maxActiveConnections);
        line("WARM c=%d unrelated GET /api/v1/features during hashing: n=%d p50=%.1f p95=%.1f max=%.1f ms", c,
                warm.unrelated.count(), warm.unrelated.percentile(50), warm.unrelated.percentile(95),
                warm.unrelated.max());
        write("levels-c" + c);
        assertThat(warm.maxActiveConnections).isZero();
    }

    @Test
    void limit() throws Exception {
        assumeTrue("limit".equals(System.getProperty("buildloft.benchmark.mode")), "benchmark mode limit");
        requireApprovedParameters();
        HashPermits permits = configuredHasher.permits();
        int n = permits.permits();
        int m = permits.maxWaiting();
        line("limit: permits=%d maxWaiting=%d maxWait=%s", n, m, identity.hash().maxWait());
        // warm up the endpoint (the first request initializes the dispatcher servlet) and the hasher
        Latencies.warmEndpoint(port, 50);
        for (int i = 0; i < 2 * n + 4; i++) {
            configuredHasher.hash(PASSWORD);
        }
        for (int burst : new int[] {n + m, 2 * (n + m), 4 * (n + m)}) {
            Burst result = burst(burst);
            line("burst of %d at once: ok=%d (latency p50=%.0f p95=%.0f max=%.0f ms); queue full=%d (latency max %.1f"
                            + " ms); wait timeout=%d (latency min %.0f max %.0f ms); unrelated during: p50=%.1f p95=%.1f"
                            + " max=%.1f ms", burst, result.ok.size(), pct(result.ok, 50), pct(result.ok, 95),
                    max(result.ok), result.queueFull.size(), max(result.queueFull), result.timeout.size(),
                    min(result.timeout), max(result.timeout), result.unrelated.percentile(50),
                    result.unrelated.percentile(95), result.unrelated.max());
            assertThat(result.ok.size() + result.queueFull.size() + result.timeout.size()).isEqualTo(burst);
        }
        write("limit-n" + n + "-m" + m);
    }

    @Test
    void blocklist() throws Exception {
        assumeTrue("blocklist".equals(System.getProperty("buildloft.benchmark.mode")), "benchmark mode blocklist");
        String file = System.getProperty("buildloft.benchmark.blocklist");
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        long before = settledHeap(memory);
        long start = System.nanoTime();
        PasswordBlocklist list = PasswordBlocklist.load(new FileSystemResource(file), 15, 128);
        long loadMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        long after = settledHeap(memory);
        line("blocklist %s: lines=%d kept=%d, load %d ms, retained heap about %.2f MiB", Path.of(file).getFileName(),
                list.linesRead(), list.size(), loadMillis, (after - before) / 1048576.0);
        assertThat(list.contains("x")).isFalse();
        // How much the list adds over the generated candidates: entries those rules already refuse.
        java.util.Set<String> kept = new java.util.HashSet<>();
        for (String raw : Files.readAllLines(Path.of(file))) {
            if (raw.isEmpty() || raw.startsWith("#") || PasswordText.hasInvalidCharacter(raw)) {
                continue;
            }
            String normalized = PasswordText.normalize(raw);
            int count = PasswordText.codePoints(normalized);
            if (count >= 15 && count <= 128) {
                kept.add(PasswordText.fold(normalized));
            }
        }
        long generated = kept.stream().filter(PredictablePasswords::isPredictable).count();
        line("blocklist %s: %d of %d kept entries are already refused by the generated candidates",
                Path.of(file).getFileName(), generated, kept.size());
        write("blocklist");
    }

    // --- measurement --------------------------------------------------------------------------------------------

    private static final class Phase {
        final List<Double> durations = Collections.synchronizedList(new ArrayList<>());
        final List<Long> allocated = Collections.synchronizedList(new ArrayList<>());
        double wallMillis;
        double processCpuCores;
        double systemCpuAvg;
        long heapBefore;
        long heapPeak;
        long heapCommittedPeak;
        long processBefore;
        long processPeak;
        long gcCount;
        long gcMillis;
        int maxActiveConnections;
        Latencies unrelated = Latencies.empty();

        double percentile(double p) {
            return pct(durations, p);
        }

        double max() {
            return PasswordHashBenchmark.max(durations);
        }

        String durationsList() {
            return durations.stream().map(d -> String.format(Locale.ROOT, "%.0f", d)).toList().toString();
        }

        double allocatedPerHash() {
            return allocated.stream().mapToLong(Long::longValue).average().orElse(0);
        }
    }

    private Phase runRounds(PasswordHasher hasher, int c, int rounds, HikariDataSource hikari, boolean sample)
            throws Exception {
        Phase phase = new Phase();
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        phase.heapBefore = sample ? settledHeap(memory) : memory.getHeapMemoryUsage().getUsed();
        phase.processBefore = os.getCommittedVirtualMemorySize();
        long gcCountBefore = gcCount();
        long gcTimeBefore = gcTime();
        AtomicBoolean done = new AtomicBoolean();
        AtomicLong heapPeak = new AtomicLong();
        AtomicLong committedPeak = new AtomicLong();
        AtomicLong processPeak = new AtomicLong();
        AtomicInteger activePeak = new AtomicInteger();
        List<Double> systemCpu = Collections.synchronizedList(new ArrayList<>());
        Thread sampler = new Thread(() -> {
            while (!done.get()) {
                heapPeak.accumulateAndGet(memory.getHeapMemoryUsage().getUsed(), Math::max);
                committedPeak.accumulateAndGet(memory.getHeapMemoryUsage().getCommitted(), Math::max);
                processPeak.accumulateAndGet(os.getCommittedVirtualMemorySize(), Math::max);
                activePeak.accumulateAndGet(hikari.getHikariPoolMXBean().getActiveConnections(), Math::max);
                double load = os.getCpuLoad();
                if (load >= 0) {
                    systemCpu.add(load);
                }
                sleep(10);
            }
        }, "bench-sampler");
        ConcurrentLinkedQueue<Double> unrelated = new ConcurrentLinkedQueue<>();
        Thread unrelatedThread = sample ? new Thread(() -> Latencies.loop(port, done, unrelated), "bench-unrelated")
                : null;
        ExecutorService pool = Executors.newFixedThreadPool(c);
        CyclicBarrier barrier = new CyclicBarrier(c);
        long cpuBefore = os.getProcessCpuTime();
        long start = System.nanoTime();
        sampler.start();
        if (unrelatedThread != null) {
            unrelatedThread.start();
        }
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < c; t++) {
                futures.add(pool.submit(() -> {
                    long id = Thread.currentThread().threadId();
                    for (int r = 0; r < rounds; r++) {
                        barrier.await(60, TimeUnit.SECONDS);
                        long allocBefore = threads.getThreadAllocatedBytes(id);
                        long t0 = System.nanoTime();
                        hasher.hash(PASSWORD);
                        phase.durations.add((System.nanoTime() - t0) / 1e6);
                        phase.allocated.add(threads.getThreadAllocatedBytes(id) - allocBefore);
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.MINUTES);
            }
        } finally {
            long wall = System.nanoTime() - start;
            long cpu = os.getProcessCpuTime() - cpuBefore;
            done.set(true);
            sampler.join(5_000);
            if (unrelatedThread != null) {
                unrelatedThread.join(5_000);
            }
            pool.shutdownNow();
            phase.wallMillis = wall / 1e6;
            phase.processCpuCores = (double) cpu / wall;
        }
        phase.systemCpuAvg = systemCpu.stream().mapToDouble(Double::doubleValue).average().orElse(-1);
        phase.heapPeak = heapPeak.get();
        phase.heapCommittedPeak = committedPeak.get();
        phase.processPeak = processPeak.get();
        phase.maxActiveConnections = activePeak.get();
        phase.gcCount = gcCount() - gcCountBefore;
        phase.gcMillis = gcTime() - gcTimeBefore;
        phase.unrelated = new Latencies(new ArrayList<>(unrelated));
        return phase;
    }

    private record Burst(List<Double> ok, List<Double> queueFull, List<Double> timeout, Latencies unrelated) {}

    private Burst burst(int callers) throws Exception {
        List<Double> ok = Collections.synchronizedList(new ArrayList<>());
        List<Double> queueFull = Collections.synchronizedList(new ArrayList<>());
        List<Double> timeout = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean done = new AtomicBoolean();
        ConcurrentLinkedQueue<Double> unrelated = new ConcurrentLinkedQueue<>();
        Thread unrelatedThread = new Thread(() -> Latencies.loop(port, done, unrelated), "bench-unrelated");
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CyclicBarrier barrier = new CyclicBarrier(callers);
        unrelatedThread.start();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await(60, TimeUnit.SECONDS);
                    long t0 = System.nanoTime();
                    try {
                        configuredHasher.hash(PASSWORD);
                        ok.add((System.nanoTime() - t0) / 1e6);
                    } catch (PasswordHashingBusyException e) {
                        double ms = (System.nanoTime() - t0) / 1e6;
                        (e.reason() == PasswordHashingBusyException.Reason.QUEUE_FULL ? queueFull : timeout).add(ms);
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(5, TimeUnit.MINUTES);
            }
        } finally {
            done.set(true);
            unrelatedThread.join(5_000);
            pool.shutdownNow();
        }
        return new Burst(ok, queueFull, timeout, new Latencies(new ArrayList<>(unrelated)));
    }

    /** Sequential GET /api/v1/features latencies (ms). */
    record Latencies(List<Double> values) {

        private static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build();

        static Latencies empty() {
            return new Latencies(List.of());
        }

        static void warmEndpoint(int port, int requests) {
            for (int i = 0; i < requests; i++) {
                get(port);
            }
        }

        static Latencies during(int port, Duration duration, AtomicBoolean stop) {
            List<Double> values = new ArrayList<>();
            Instant end = Instant.now().plus(duration);
            while (Instant.now().isBefore(end) && (stop == null || !stop.get())) {
                values.add(get(port));
                sleep(20);
            }
            return new Latencies(values);
        }

        static void loop(int port, AtomicBoolean done, ConcurrentLinkedQueue<Double> into) {
            while (!done.get()) {
                into.add(get(port));
                sleep(20);
            }
        }

        static double get(int port) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/features"))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            long t0 = System.nanoTime();
            try {
                HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    throw new IllegalStateException("unexpected status " + response.statusCode());
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return (System.nanoTime() - t0) / 1e6;
        }

        int count() {
            return values.size();
        }

        double percentile(double p) {
            return pct(values, p);
        }

        double max() {
            return PasswordHashBenchmark.max(values);
        }
    }

    // --- helpers ------------------------------------------------------------------------------------------------

    /**
     * DEC-027: benchmarks measure at least the approved parameters. The startup guard already refuses lower values in
     * every environment; this is a second check inside the benchmark itself.
     */
    private void requireApprovedParameters() {
        // No hash here: the levels mode's first round must stay cold.
        assertThat(identity.hash().meetsFloor()).as("Argon2id parameters at the approved floor").isTrue();
    }

    /** The pool starts lazily; open and close one connection so its metrics exist before sampling. */
    static HikariDataSource startedPool(DataSource dataSource) throws java.sql.SQLException {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        try (var connection = hikari.getConnection()) {
            connection.isValid(5);
        }
        if (hikari.getHikariPoolMXBean() == null) {
            throw new IllegalStateException("connection pool metrics unavailable");
        }
        return hikari;
    }

    static double pct(List<Double> values, double p) {
        if (values.isEmpty()) {
            return Double.NaN;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    static double max(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
    }

    static double min(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN);
    }

    private static long settledHeap(MemoryMXBean memory) {
        for (int i = 0; i < 3; i++) {
            System.gc();
            sleep(200);
        }
        return memory.getHeapMemoryUsage().getUsed();
    }

    private static long gcCount() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(GarbageCollectorMXBean::getCollectionCount)
                .sum();
    }

    private static long gcTime() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(GarbageCollectorMXBean::getCollectionTime)
                .sum();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void line(String format, Object... args) {
        String text = String.format(Locale.ROOT, format, args);
        report.add(text);
        System.out.println("BENCH " + text);
    }

    private void write(String name) throws IOException {
        Path dir = Path.of("target", "benchmark");
        Files.createDirectories(dir);
        Files.write(dir.resolve(name + ".txt"), report);
    }
}
