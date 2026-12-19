package app.buildloft.identity.throttle;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.identity.support.TestAccounts;
import app.buildloft.support.PostgresTestConfig;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Subtask 4 performance evidence: {@code EXPLAIN ANALYZE} of the counter statements, the known-network and grant
 * lookups and the three retention selections at 100,000 rows per table, and the latency of single counter statements
 * run one after another. Point lookups and the upsert must use their primary keys; the printed plans and timings are
 * the measurement. Concurrent latency and lock waits are in {@code ThrottleConcurrencyTest}.
 */
@SpringBootTest(properties = "buildloft.jobs.enabled=false")
@Import(PostgresTestConfig.class)
class ThrottleQueryPlanTest {

    @Autowired JdbcClient jdbc;
    @Autowired ApplicationContext context;
    @Autowired ThrottleRepository repository;

    private String explain(String sql) {
        return String.join("\n", jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) " + sql).query(String.class).list());
    }

    @Test
    void counterStatementsLookupsAndRetentionAtOneHundredThousandRows() {
        TestAccounts.from(context).deleteAll();
        Instant hour = Instant.now().truncatedTo(ChronoUnit.HOURS);
        // 100,000 counter rows: 47,500 keys in the current and the previous hour, 5,000 rows older than two hours.
        jdbc.sql("""
                INSERT INTO auth_throttle (scope, key, window_start, count)
                SELECT CASE g % 4 WHEN 0 THEN 'login-network' WHEN 1 THEN 'pair-failures'
                                  WHEN 2 THEN 'signup-address' ELSE 'account-failures' END,
                       sha256(convert_to(g::text, 'UTF8')), w.start, 1 + g % 5
                  FROM generate_series(1, 47500) g
                 CROSS JOIN (VALUES (CAST(:current AS timestamptz)), (CAST(:previous AS timestamptz))) AS w(start)""")
                .param("current", hour.toString()).param("previous", hour.minusSeconds(3600).toString()).update();
        jdbc.sql("""
                INSERT INTO auth_throttle (scope, key, window_start, count)
                SELECT 'login-network', sha256(convert_to('old' || g, 'UTF8')), now() - interval '3 hours', 1
                  FROM generate_series(1, 5000) g""").update();
        // 10,000 accounts, 10 known networks each (5 % expired), 10 grants each (5 % expired over a day ago).
        jdbc.sql("""
                INSERT INTO account (email_normalized, email_delivery, unverified_delete_at)
                SELECT 'plan' || g || '@example.test', 'plan' || g || '@example.test', now() + interval '30 days'
                  FROM generate_series(1, 10000) g""").update();
        jdbc.sql("""
                INSERT INTO known_network (account_id, network_key, last_success_at)
                SELECT a.id, sha256(convert_to(a.id || '-' || n, 'UTF8')),
                       CASE WHEN (a.id + n) % 20 = 0 THEN now() - interval '8 days' ELSE now() - make_interval(mins => n) END
                  FROM account a CROSS JOIN generate_series(1, 10) n""").update();
        jdbc.sql("""
                INSERT INTO recovery_grant (grant_hash, account_id, credentials_version, created_at, expires_at)
                SELECT sha256(convert_to('grant-' || a.id || '-' || n, 'UTF8')), a.id, 0,
                       CASE WHEN (a.id + n) % 20 = 0 THEN now() - interval '3 days' ELSE now() END,
                       CASE WHEN (a.id + n) % 20 = 0 THEN now() - interval '2 days' ELSE now() + interval '15 minutes' END
                  FROM account a CROSS JOIN generate_series(1, 10) n""").update();
        for (String table : new String[] {"auth_throttle", "known_network", "recovery_grant", "account"}) {
            jdbc.sql("ANALYZE " + table).update();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM auth_throttle").query(Long.class).single()).isEqualTo(100_000);
        long anyAccount = jdbc.sql("SELECT min(id) + 777 FROM account").query(Long.class).single();

        String key = "sha256(convert_to('777', 'UTF8'))";
        String current = "'" + hour + "'::timestamptz";
        String previous = "'" + hour.minusSeconds(3600) + "'::timestamptz";
        String admit = """
                INSERT INTO auth_throttle AS t (scope, key, window_start, count)
                SELECT 'pair-failures', %1$s, %2$s, 1
                 WHERE (SELECT coalesce(max(p.count), 0) FROM auth_throttle p
                         WHERE p.scope = 'pair-failures' AND p.key = %1$s AND p.window_start = %3$s) < 1000000
                ON CONFLICT (scope, key, window_start) DO UPDATE SET count = t.count + 1
                 WHERE t.count + (SELECT coalesce(max(p.count), 0) FROM auth_throttle p
                                   WHERE p.scope = 'pair-failures' AND p.key = %1$s AND p.window_start = %3$s) < 1000000
                RETURNING t.count""".formatted(key, current, previous);
        String[][] point = {
                {"counter admit (conditional upsert, existing row)", admit, "auth_throttle_pkey"},
                {"counter read (two windows)", "SELECT window_start, count FROM auth_throttle WHERE scope = 'pair-failures'"
                        + " AND key = " + key + " AND window_start IN (" + current + ", " + previous + ")", "auth_throttle_pkey"},
                {"known network check", "SELECT EXISTS (SELECT 1 FROM known_network WHERE account_id = " + anyAccount
                        + " AND network_key = sha256(convert_to('" + anyAccount + "-3', 'UTF8'))"
                        + " AND last_success_at > now() - interval '7 days')", "known_network_pkey"},
                {"grant consume (conditional update)", "UPDATE recovery_grant g SET used_at = now()"
                        + " WHERE g.grant_hash = sha256(convert_to('grant-" + anyAccount + "-4', 'UTF8')) AND g.account_id = "
                        + anyAccount + " AND g.used_at IS NULL AND g.failures < 3 AND g.expires_at > now()"
                        + " AND g.credentials_version = (SELECT a.credentials_version FROM account a WHERE a.id = g.account_id)",
                        "recovery_grant_pkey"},
        };
        for (String[] q : point) {
            String first = explain(q[1]);
            String second = explain(q[1]);
            assertThat(first).as(q[0]).contains(q[2]).doesNotContain("Seq Scan");
            assertThat(second).as(q[0]).contains(q[2]).doesNotContain("Seq Scan");
            System.out.println("MEASUREMENT identity subtask 4 " + q[0] + " (first run):\n" + first);
            System.out.println("MEASUREMENT identity subtask 4 " + q[0] + " (second run):\n" + second);
        }
        String[][] retention = {
                {"auth_throttle retention select", "SELECT ctid FROM auth_throttle WHERE window_start < now() - interval '2 hours' LIMIT 5000"},
                {"known_network retention select", "SELECT ctid FROM known_network WHERE last_success_at < now() - interval '7 days' LIMIT 5000"},
                {"recovery_grant retention select", "SELECT grant_hash FROM recovery_grant WHERE expires_at < now() - interval '1 day' LIMIT 5000"},
        };
        for (String[] q : retention) {
            String first = explain(q[1]);
            String second = explain(q[1]);
            assertThat(first).as(q[0]).contains("Limit");
            System.out.println("MEASUREMENT identity subtask 4 " + q[0] + " (first run):\n" + first);
            System.out.println("MEASUREMENT identity subtask 4 " + q[0] + " (second run):\n" + second);
        }

        // Single statements one after another through the repository (connection from the pool, autocommit, commit
        // included): 1,000 admits on existing keys of the 100,000-row table, then 1,000 two-window reads.
        long[] admits = new long[1000];
        long[] reads = new long[1000];
        for (int i = 0; i < 1000; i++) {
            byte[] k = jdbc.sql("SELECT sha256(convert_to(:g, 'UTF8'))").param("g", Integer.toString(4 * i + 1)).query(byte[].class).single();
            long t = System.nanoTime();
            repository.admit("pair-failures", k, hour, hour.minusSeconds(3600), 1_000_000);
            admits[i] = System.nanoTime() - t;
            t = System.nanoTime();
            repository.counts("pair-failures", k, hour, hour.minusSeconds(3600));
            reads[i] = System.nanoTime() - t;
        }
        System.out.println("MEASUREMENT identity subtask 4 counter admit, 1000 sequential, first 50: " + stats(Arrays.copyOf(admits, 50))
                + "; remaining 950: " + stats(Arrays.copyOfRange(admits, 50, 1000)));
        System.out.println("MEASUREMENT identity subtask 4 counter read, 1000 sequential, first 50: " + stats(Arrays.copyOf(reads, 50))
                + "; remaining 950: " + stats(Arrays.copyOfRange(reads, 50, 1000)));
        TestAccounts.from(context).deleteAll();
    }

    private static String stats(long[] nanos) {
        long[] s = nanos.clone();
        Arrays.sort(s);
        return String.format("p50 %.2f ms, p95 %.2f ms, max %.2f ms", s[s.length / 2] / 1e6,
                s[(int) Math.ceil(0.95 * s.length) - 1] / 1e6, s[s.length - 1] / 1e6);
    }
}
