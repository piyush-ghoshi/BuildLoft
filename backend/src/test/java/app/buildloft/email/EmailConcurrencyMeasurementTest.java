package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.email.EmailConcurrencyExperiment.Result;
import app.buildloft.support.PostgresTestConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Measures and verifies what the three throttle limits do when requests arrive at the same instant, on a real
 * PostgreSQL with the application's own enqueue code. Limits are set low so a burst can reach them: recipient 5,
 * requester 10, global 20 per hour. The connection pool is 60 so that 50 transactions can really run at once.
 * "In flight" is the number of enqueue transactions allowed to run together: production has at most one per
 * pooled connection, and the default pool is 10, so 10 in flight models production defaults and 25 or 50 are
 * stress cases beyond them.
 *
 * <p>Every scenario runs {@value #RUNS} times because overshoot depends on timing; the run with the most
 * accepted messages is reported. The table is written to {@code target/email-concurrency.md}.
 */
@SpringBootTest(properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.email.provider=recording",
        "buildloft.email.from-address=noreply@example.test",
        "buildloft.email.hash-secret=integration-test-secret-0123456789abcdef",
        "buildloft.email.throttle.verification.recipient-per-hour=5",
        "buildloft.email.throttle.verification.requester-per-hour=10",
        "buildloft.email.throttle.verification.global-per-hour=20",
        // The identity startup check (FR-ID-177) requires the VERIFICATION network ceiling to stay at or below 80 % of
        // the requester cap set above; identity endpoints are not used by this test.
        "buildloft.identity.throttle.verification-class-per-network=8/1h",
        "spring.datasource.hikari.maximum-pool-size=60",
        "spring.datasource.hikari.minimum-idle=60"
})
@Import(PostgresTestConfig.class)
class EmailConcurrencyMeasurementTest {

    static final int RUNS = 5;
    static final int RECIPIENT_LIMIT = 5;
    static final int REQUESTER_LIMIT = 10;
    static final int GLOBAL_LIMIT = 20;
    /** {requests, in flight}. */
    static final int[][] LEVELS = {{10, 10}, {25, 10}, {25, 25}, {50, 10}, {50, 50}};

    static final List<String> TABLE = new ArrayList<>();

    @Autowired EmailService service;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;

    private int tagCounter;

    private String tag() {
        return "t" + (++tagCounter) + "x" + System.nanoTime() % 100000;
    }

    /** A scenario: how many messages are already accepted, and how one burst request is built. */
    private interface Build {
        EmailRequest at(String tag, String phase, int i);
    }

    private Result worst(EmailConcurrencyExperiment lab, String name, int limit, int already, int n, int cap, Build build) throws Exception {
        Result worst = null;
        int errors = 0;
        long deadlocks = 0;
        for (int run = 0; run < RUNS; run++) {
            lab.reset();
            String t = tag();
            lab.prefill(already, i -> build.at(t, "p", i));
            Result r = lab.burst(n, i -> build.at(t, "b", i), cap);
            errors += r.errors();
            deadlocks += r.deadlockDelta();
            if (worst == null || r.queued() > worst.queued()) {
                worst = r;
            }
        }
        Result total = new Result(worst.requests(), worst.queued(), worst.throttled(), worst.duplicate(), errors, worst.firstError(),
                worst.p50Ms(), worst.p95Ms(), worst.maxMs(), worst.maxWaitingLocks(), deadlocks, worst.jobs(), worst.messages());
        TABLE.add(total.line(name, limit, Math.max(0, limit - already), cap));
        return total;
    }

    @Test
    void measureAndVerifyAllScenarios() throws Exception {
        TABLE.clear();
        TABLE.add("| Scenario | Requests | In flight | Limit | Allowed in burst | Accepted (worst of " + RUNS + ") | Throttled | Max overshoot | Errors | Latency p50 / p95 / max ms (worst run) | Max waiting locks | Deadlocks | First error |");
        TABLE.add("|---|---|---|---|---|---|---|---|---|---|---|---|---|");
        EmailConcurrencyExperiment lab = new EmailConcurrencyExperiment(service, transactions, jdbc, dataSource);

        List<String> problems = new ArrayList<>();
        for (int[] level : LEVELS) {
            int n = level[0];
            int cap = level[1];
            String at = " at " + n + " requests, " + cap + " in flight";

            // Recipient limit: many requests for one address.
            Result recipientFresh = worst(lab, "recipient: same address, none accepted yet", RECIPIENT_LIMIT, 0, n, cap,
                    (t, ph, i) -> request(t + ph + i, MessageType.VERIFICATION, "victim" + t + "@example.com"));
            Result recipientEdge = worst(lab, "recipient: same address, 4 of 5 accepted", RECIPIENT_LIMIT, RECIPIENT_LIMIT - 1, n, cap,
                    (t, ph, i) -> request(t + ph + i, MessageType.VERIFICATION, "victim" + t + "@example.com"));
            // Requester limit: one source, many different recipients.
            Result requesterFresh = worst(lab, "requester: one source, many addresses, none accepted yet", REQUESTER_LIMIT, 0, n, cap,
                    (t, ph, i) -> request(t + ph + i, MessageType.VERIFICATION, t + ph + i + "@example.com", "net-" + t));
            Result requesterEdge = worst(lab, "requester: one source, 9 of 10 accepted", REQUESTER_LIMIT, REQUESTER_LIMIT - 1, n, cap,
                    (t, ph, i) -> request(t + ph + i, MessageType.VERIFICATION, t + ph + i + "@example.com", "net-" + t));
            // Global limit: many sources and addresses.
            Result globalFresh = worst(lab, "global: many sources, none accepted yet", GLOBAL_LIMIT, 0, n, cap,
                    (t, ph, i) -> request(t + ph + i, MessageType.VERIFICATION, t + ph + i + "@example.com", "net-" + t + ph + i));
            Result globalEdge = worst(lab, "global: many sources, 19 of 20 accepted", GLOBAL_LIMIT, GLOBAL_LIMIT - 1, n, cap,
                    (t, ph, i) -> request(t + ph + i, MessageType.VERIFICATION, t + ph + i + "@example.com", "net-" + t + ph + i));
            // Identical idempotency keys.
            Result keySame = worst(lab, "idempotency: same key, same address", 1, 0, n, cap,
                    (t, ph, i) -> request(t + "one", MessageType.VERIFICATION, "same" + t + "@example.com"));
            Result keyDifferent = worst(lab, "idempotency: same key, different addresses", 1, 0, n, cap,
                    (t, ph, i) -> request(t + "one", MessageType.VERIFICATION, t + ph + i + "@example.com"));

            for (Result r : List.of(recipientFresh, recipientEdge, requesterFresh, requesterEdge, globalFresh, globalEdge, keySame, keyDifferent)) {
                if (r.errors() != 0) {
                    problems.add("unexpected failures" + at + ": " + r.firstError());
                }
                if (r.deadlockDelta() != 0) {
                    problems.add("deadlocks" + at + ": " + r.deadlockDelta());
                }
            }
            // Verified behavior, asserted at every level.
            if (recipientFresh.queued() != RECIPIENT_LIMIT) {
                problems.add("recipient limit not exact" + at + ": " + recipientFresh.queued());
            }
            if (recipientEdge.queued() != 1) {
                problems.add("recipient limit not exact at the boundary" + at + ": " + recipientEdge.queued());
            }
            if (keySame.queued() != 1 || keySame.jobs() != 1 || keySame.messages() != 1) {
                problems.add("same key and address created more than one message" + at);
            }
            if (keyDifferent.queued() != 1 || keyDifferent.jobs() != 1 || keyDifferent.messages() != 1) {
                problems.add("same key and different addresses created more than one message" + at);
            }
            // Requester limit: exact, because requests from one source take the same lock.
            if (requesterFresh.queued() != REQUESTER_LIMIT) {
                problems.add("requester limit not exact" + at + ": accepted " + requesterFresh.queued());
            }
            if (requesterEdge.queued() != 1) {
                problems.add("requester limit not exact at the boundary" + at + ": accepted " + requesterEdge.queued());
            }
            // Global limit: soft by design. Overshoot can never exceed the other transactions that were open at the
            // same moment, so it is bounded by (transactions in flight - 1).
            int bound = Math.min(n, cap) - 1;
            requesterOvershoot = Math.max(requesterOvershoot, Math.max(requesterFresh.overshoot(REQUESTER_LIMIT), requesterEdge.overshoot(1)));
            globalOvershoot = Math.max(globalOvershoot, Math.max(globalFresh.overshoot(GLOBAL_LIMIT), globalEdge.overshoot(1)));
            if (globalFresh.overshoot(GLOBAL_LIMIT) > bound || globalEdge.overshoot(1) > bound) {
                problems.add("global overshoot above the bound of " + bound + at);
            }
        }
        Path out = Path.of("target", "email-concurrency.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, String.join("\n", TABLE) + "\n\nMax requester overshoot: " + requesterOvershoot
                + "\nMax global overshoot: " + globalOvershoot + "\n");
        System.out.println(String.join("\n", TABLE));
        System.out.println("Max requester overshoot: " + requesterOvershoot + ", max global overshoot: " + globalOvershoot);
        assertThat(problems).isEmpty();
    }

    private int requesterOvershoot;
    private int globalOvershoot;

    /**
     * Every request takes two locks (its address and its requester). If they were taken in different orders, two
     * requests that share both in crossed combinations could wait on each other forever. Four addresses and four
     * requesters give every crossing; 50 requests at once, 20 rounds. Deadlocks are read from the database's own counter.
     */
    @Test
    void crossedAddressAndRequesterCombinationsNeverDeadlockAndKeepBothLimitsExact() throws Exception {
        EmailConcurrencyExperiment lab = new EmailConcurrencyExperiment(service, transactions, jdbc, dataSource);
        long deadlocks = 0;
        int errors = 0;
        for (int round = 0; round < 20; round++) {
            lab.reset();
            String t = tag();
            // 4 addresses x 4 requesters; the pairing changes with the index so both orders of every pair occur.
            Result r = lab.burst(50, i -> request(t + "k" + i, MessageType.VERIFICATION,
                    t + "addr" + (i % 4) + "@example.com", "net-" + t + ((i / 4 + i) % 4)), 50);
            deadlocks += r.deadlockDelta();
            errors += r.errors();
            assertThat(r.firstError()).as("round " + round).isNull();
            assertThat(jdbc.sql("SELECT coalesce(max(c), 0) FROM (SELECT count(*) c FROM email_message WHERE status = 'PENDING' GROUP BY recipient) x")
                    .query(Integer.class).single()).as("most messages for one address, round " + round).isLessThanOrEqualTo(RECIPIENT_LIMIT);
            assertThat(jdbc.sql("SELECT coalesce(max(c), 0) FROM (SELECT count(*) c FROM email_message WHERE status = 'PENDING' GROUP BY requester_hash) x")
                    .query(Integer.class).single()).as("most messages for one requester, round " + round).isLessThanOrEqualTo(REQUESTER_LIMIT);
        }
        assertThat(deadlocks).as("deadlocks reported by PostgreSQL over 20 rounds of 50").isZero();
        assertThat(errors).isZero();
    }
}
