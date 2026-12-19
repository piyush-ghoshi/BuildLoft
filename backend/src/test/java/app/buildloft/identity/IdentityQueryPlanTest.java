package app.buildloft.identity;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.identity.support.TestAccounts;
import app.buildloft.support.PostgresTestConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Query plans for the account lookups and the event retention selections at 100,000 rows (subtask 2 performance
 * evidence). Guards that each uses its index; the printed plans are the measurement. Cold timings on a restarted
 * server are recorded separately in docs/progress.md.
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class IdentityQueryPlanTest {

    @Autowired JdbcClient jdbc;
    @Autowired ApplicationContext context;

    private String explain(String sql) {
        return String.join("\n", jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) " + sql).query(String.class).list());
    }

    @Test
    void lookupsAndRetentionSelectionsUseTheirIndexesAtOneHundredThousandRows() {
        TestAccounts.from(context).deleteAll();
        // 100,000 accounts: half email verified, half unverified with spread deletion times.
        jdbc.sql("""
                INSERT INTO account (email_normalized, email_delivery, email_verified_at, unverified_delete_at)
                SELECT 'user' || g || '@example.test', 'User' || g || '@example.test',
                       CASE WHEN g % 2 = 0 THEN now() END,
                       CASE WHEN g % 2 = 1 THEN now() + make_interval(mins => g % 43200) END
                  FROM generate_series(1, 100000) g""").update();
        // Realistic event shape: most events inside the 90-day window, a few expired; keys only on recent events
        // plus some just past 7 days.
        jdbc.sql("""
                INSERT INTO security_event (occurred_at, event_type, account_id)
                SELECT now() - make_interval(mins => g % 120000), 'LOGIN_SUCCEEDED', (g % 100000) + 1
                  FROM generate_series(1, 100000) g""").update();
        jdbc.sql("""
                INSERT INTO security_event (occurred_at, event_type)
                SELECT now() - interval '95 days', 'LOGIN_FAILED' FROM generate_series(1, 6000)""").update();
        jdbc.sql("""
                INSERT INTO security_event (occurred_at, event_type, network_key)
                SELECT now() - make_interval(mins => g % 14400), 'LOGIN_FAILED', sha256(convert_to(g::text, 'UTF8'))
                  FROM generate_series(1, 10000) g""").update();
        jdbc.sql("""
                INSERT INTO security_event (occurred_at, event_type, network_key)
                SELECT now() - interval '8 days', 'LOGIN_FAILED', sha256(convert_to(g::text, 'UTF8'))
                  FROM generate_series(1, 6000) g""").update();
        jdbc.sql("ANALYZE account").update();
        jdbc.sql("ANALYZE security_event").update();

        String[][] queries = {
                {"by email", "SELECT * FROM account WHERE email_normalized = 'user77777@example.test'", "account_email_unique"},
                {"by id", "SELECT * FROM account WHERE id = 77777", "account_pkey"},
                {"event retention select", "SELECT id FROM security_event WHERE occurred_at < now() - interval '90 days' LIMIT 5000",
                        "security_event_occurred"},
                {"network key select", "SELECT id FROM security_event WHERE network_key IS NOT NULL"
                        + " AND occurred_at < now() - interval '7 days' LIMIT 5000", "security_event_network_key"},
        };
        for (String[] q : queries) {
            String first = explain(q[1]);
            String second = explain(q[1]);
            assertThat(first).as(q[0]).contains(q[2]).doesNotContain("Seq Scan");
            assertThat(second).as(q[0]).contains(q[2]).doesNotContain("Seq Scan");
            System.out.println("MEASUREMENT identity subtask 2 " + q[0] + " (first run):\n" + first);
            System.out.println("MEASUREMENT identity subtask 2 " + q[0] + " (second run):\n" + second);
        }
        TestAccounts.from(context).deleteAll();
    }
}
