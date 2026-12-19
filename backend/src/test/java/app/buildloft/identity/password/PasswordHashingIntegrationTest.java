package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.support.LogCapture;
import app.buildloft.support.PostgresTestConfig;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The hashing beans in the real application on a real PostgreSQL: approved defaults, no connection or transaction held
 * while hashing (FR-ID-025, Property 8), and nothing about the password in logs (FR-ID-026).
 */
@SpringBootTest(properties = "buildloft.jobs.enabled=false")
@Import(PostgresTestConfig.class)
class PasswordHashingIntegrationTest {

    @Autowired PasswordHasher hasher;
    @Autowired PasswordPolicy policy;
    @Autowired PasswordBlocklist blocklist;
    @Autowired IdentityProperties identity;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;
    @Autowired ApplicationContext context;

    @Test
    void theApplicationUsesTheApprovedParametersAndTheConfiguredPool() {
        assertThat(identity.hash().meetsFloor()).isTrue();
        assertThat(identity.hash().memoryKib()).isEqualTo(19456);
        assertThat(identity.hash().iterations()).isEqualTo(2);
        assertThat(identity.hash().parallelism()).isEqualTo(1);
        assertThat(hasher.permits().permits()).isEqualTo(identity.hash().permits());
        assertThat(hasher.permits().maxWaiting()).isEqualTo(identity.hash().maxWaiting());
        assertThat(hasher.hash("tulip kettle 9q violin")).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");
        // no list is bundled yet; the policy still refuses generated and context candidates
        assertThat(blocklist.size()).isZero();
        assertThat(policy.check("123456789012345", null)).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(policy.check("my buildloft password", null)).contains(PasswordProblem.TOO_EASY_TO_GUESS);
    }

    /**
     * DEC-027: the approved configuration end to end in the real application context (default profile, LOCAL): real
     * Argon2id at 19456 KiB, 2 iterations, parallelism 1; hash, verify and rehash detection. No reduced parameters.
     */
    @Test
    void theRealApprovedConfigurationHashesVerifiesAndDetectsWeakerHashes() {
        assertThat(context.getBeansOfType(PasswordHasher.class)).hasSize(1);
        String stored = hasher.hash("tulip kettle 9q violin");
        assertThat(stored).matches("\\$argon2id\\$v=19\\$m=19456,t=2,p=1\\$[A-Za-z0-9+/]{22}\\$[A-Za-z0-9+/]{43}");
        assertThat(hasher.matches("tulip kettle 9q violin", stored)).isTrue();
        assertThat(hasher.matches("tulip kettle 9q violiN", stored)).isFalse();
        assertThat(hasher.needsRehash(stored)).as("a hash made with the current parameters").isFalse();

        // hashes made with weaker parameters (the library default, one pass) still verify and ask for a rehash
        String libraryDefault = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode("tulip kettle 9q violin");
        String onePass = new Argon2PasswordEncoder(16, 32, 1, 19456, 1).encode("tulip kettle 9q violin");
        for (String weaker : new String[] {libraryDefault, onePass}) {
            assertThat(hasher.matches("tulip kettle 9q violin", weaker)).as(weaker).isTrue();
            assertThat(hasher.needsRehash(weaker)).as(weaker).isTrue();
        }
        // the rehash produces a current hash
        String rehashed = hasher.hash("tulip kettle 9q violin");
        assertThat(hasher.needsRehash(rehashed)).isFalse();
        assertThat(rehashed).isNotEqualTo(stored);
    }

    @Test
    void hashingAndVerifyingInsideATransactionAreRefused() {
        String stored = hasher.hash("tulip kettle 9q violin");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            jdbc.sql("SELECT 1").query(Integer.class).single();
            hasher.hash("tulip kettle 9q violin");
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("must not run inside a database transaction");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> hasher.matches("tulip kettle 9q violin",
                stored))).isInstanceOf(IllegalStateException.class);
        // and the same call outside works
        assertThat(hasher.matches("tulip kettle 9q violin", stored)).isTrue();
    }

    @Test
    void concurrentHashingHoldsNoDatabaseConnection() throws Exception {
        HikariDataSource hikari = PasswordHashBenchmark.startedPool(dataSource);
        assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isZero();
        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger samples = new AtomicInteger();
        Thread sampler = new Thread(() -> {
            while (!done.get()) {
                maxActive.accumulateAndGet(hikari.getHikariPoolMXBean().getActiveConnections(), Math::max);
                samples.incrementAndGet();
                try {
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        int callers = hasher.permits().permits() + hasher.permits().maxWaiting();
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            sampler.start();
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> hasher.hash("tulip kettle 9q violin")));
            }
            for (Future<String> f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            done.set(true);
            sampler.join(5_000);
            pool.shutdownNow();
        }
        assertThat(samples.get()).isGreaterThan(10);
        assertThat(maxActive.get()).as("connections in use while hashing and waiting").isZero();
    }

    @Test
    void passwordsAndHashesNeverReachTheLogs() {
        String secret = "Zebra-Quill-Orbit-7734-secret";
        String fullWidth = "Ｚｅｂｒａ-Ｑｕｉｌｌ-Ｏｒｂｉｔ-７７３４-ｓｅｃｒｅｔ";
        Logger app = (Logger) LoggerFactory.getLogger("app.buildloft");
        Logger security = (Logger) LoggerFactory.getLogger("org.springframework.security");
        Level appLevel = app.getLevel();
        Level securityLevel = security.getLevel();
        app.setLevel(Level.DEBUG);
        security.setLevel(Level.DEBUG);
        String stored;
        try (LogCapture logs = LogCapture.of("")) {
            stored = hasher.hash(fullWidth);
            assertThat(hasher.matches(secret, stored)).isTrue();
            assertThat(hasher.matches(secret + "x", stored)).isFalse();
            assertThat(hasher.matches(secret, "$argon2id$v=19$m=19456,t=2,p=1$broken$" + secret)).isFalse();
            hasher.needsRehash(stored);
            policy.check(secret, "zebra@example.org");
            policy.check(secret + "\u0000", "zebra@example.org");
            policy.check("Zebra-Quill-Orbit", "zebra-quill-orbit@example.org");
            Exception inTransaction = null;
            try {
                transactions.executeWithoutResult(status -> hasher.hash(secret));
            } catch (IllegalStateException e) {
                inTransaction = e;
            }
            assertThat(inTransaction).isNotNull();
            assertThat(inTransaction.getMessage()).doesNotContain(secret);
            String text = logs.text();
            assertThat(text).doesNotContain(secret).doesNotContain(fullWidth).doesNotContain("Zebra-Quill-Orbit")
                    .doesNotContain(stored).doesNotContain(stored.substring(stored.lastIndexOf('$') + 1));
        } finally {
            app.setLevel(appLevel);
            security.setLevel(securityLevel);
        }
        assertThat(PasswordProblem.TOO_EASY_TO_GUESS.toString()).doesNotContain(secret);
    }
}
