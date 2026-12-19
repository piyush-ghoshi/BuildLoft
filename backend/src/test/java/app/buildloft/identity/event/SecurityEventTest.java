package app.buildloft.identity.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.account.Account;
import app.buildloft.identity.support.TestAccounts;
import app.buildloft.jobs.JobMaintenance;
import app.buildloft.support.PostgresTestConfig;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Security events on a real PostgreSQL: FR-ID-110 (content), FR-ID-111 (90 and 7 day retention in bounded batches,
 * run by the real maintenance task list) and FR-ID-141 (events outlive the account). Also the transaction boundary of
 * the recorder.
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class SecurityEventTest {

    /** {@code JobMaintenance.MAX_BATCHES_PER_RUN} times the default batch size of 5000. */
    private static final int ROWS_PER_RUN = 20 * 5000;

    @Autowired SecurityEventRecorder recorder;
    @Autowired IdentityProperties identity;
    @Autowired JobMaintenance maintenance;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired DataSource dataSource;
    @Autowired ApplicationContext context;

    TestAccounts testAccounts;

    @BeforeEach
    void clean() {
        testAccounts = TestAccounts.from(context);
        testAccounts.deleteAll();
    }

    private static byte[] key(int seed) {
        byte[] k = new byte[SecurityEventRecorder.NETWORK_KEY_LENGTH];
        for (int i = 0; i < k.length; i++) {
            k[i] = (byte) (seed + i);
        }
        return k;
    }

    private long count(String where) {
        return jdbc.sql("SELECT count(*) FROM security_event WHERE " + where).query(Long.class).single();
    }

    /** Inserts {@code rows} events {@code age} old, with or without a network key. */
    private void insertAged(int rows, String age, boolean withKey) {
        jdbc.sql("""
                        INSERT INTO security_event (occurred_at, event_type, network_key)
                        SELECT now() - CAST(:age AS interval), 'LOGIN_FAILED',
                               CASE WHEN :withKey THEN sha256(convert_to(g::text, 'UTF8')) END
                          FROM generate_series(1, :rows) g""")
                .param("age", age).param("withKey", withKey).param("rows", rows).update();
    }

    // ----- content -----

    @Test
    void anEventHoldsOnlyItsTypeTimeAccountAndNetworkKey() {
        Account account = testAccounts.verified(TestAccounts.uniqueEmail());
        recorder.record(SecurityEventType.LOGIN_SUCCEEDED, account.id(), key(7));
        recorder.record(SecurityEventType.LOGIN_FAILED, null, null);

        var rows = jdbc.sql("SELECT event_type, account_id, network_key, occurred_at FROM security_event ORDER BY id")
                .query((rs, n) -> List.of(rs.getString(1), String.valueOf(rs.getObject(2)),
                        rs.getBytes(3) == null ? "null" : HexFormat.of().formatHex(rs.getBytes(3)),
                        String.valueOf(rs.getObject(4) != null)))
                .list();
        assertThat(rows).containsExactly(
                List.of("LOGIN_SUCCEEDED", String.valueOf(account.id()), HexFormat.of().formatHex(key(7)), "true"),
                List.of("LOGIN_FAILED", "null", "null", "true"));
    }

    @Test
    void noEventOfAnyTypeContainsTheAddressPasswordHashTokenOrSessionIdentifier() {
        String email = TestAccounts.uniqueEmail();
        Account account = testAccounts.verified(email);
        String passwordHash = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0$aGFzaGhhc2hoYXNo";
        jdbc.sql("UPDATE account SET password_hash = :h WHERE id = :id").param("h", passwordHash).param("id", account.id()).update();

        for (SecurityEventType type : SecurityEventType.values()) {
            recorder.record(type, account.id(), key(type.ordinal()));
        }

        List<String> dump = jdbc.sql("SELECT row_to_json(e)::text FROM security_event e").query(String.class).list();
        assertThat(dump).hasSize(SecurityEventType.values().length);
        String localPart = email.substring(0, email.indexOf('@')).toLowerCase(Locale.ROOT);
        for (String row : dump) {
            assertThat(row.toLowerCase(Locale.ROOT)).doesNotContain(email.toLowerCase(Locale.ROOT)).doesNotContain(localPart)
                    .doesNotContain("@").doesNotContain("argon2").doesNotContain(passwordHash.toLowerCase(Locale.ROOT));
        }
        // Tokens and session identifiers have nowhere to go: the recorder takes a type, an account and a 32-byte key,
        // and the table has no other column (AccountSchemaTest pins the column list).
        assertThat(SecurityEventRecorder.class.getMethods()).filteredOn(m -> m.getName().equals("record"))
                .singleElement().satisfies(m -> assertThat(m.getParameterTypes())
                        .containsExactly(SecurityEventType.class, Long.class, byte[].class));
    }

    @Test
    void aNetworkKeyMustBeExactlyThirtyTwoBytes() {
        assertThatThrownBy(() -> recorder.record(SecurityEventType.THROTTLED, null, new byte[31]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> recorder.record(SecurityEventType.THROTTLED, null, new byte[33]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO security_event (event_type, network_key) VALUES ('THROTTLED', :k)")
                .param("k", new byte[16]).update()).as("the column check").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO security_event (event_type) VALUES ('student@example.org')").update())
                .as("the type column accepts only a type name").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("true")).isZero();
    }

    // ----- transaction boundaries -----

    @Test
    void anEventJoinsTheCallersTransactionAndOtherwiseCommitsAtOnce() throws Exception {
        Account account = testAccounts.verified(TestAccounts.uniqueEmail());

        transactions.executeWithoutResult(tx -> {
            recorder.record(SecurityEventType.PASSWORD_CHANGED, account.id(), null);
            tx.setRollbackOnly();
        });
        assertThat(count("true")).as("rolled back with the change it describes").isZero();

        transactions.executeWithoutResult(tx -> {
            recorder.record(SecurityEventType.PASSWORD_CHANGED, account.id(), null);
            try {
                assertThat(countOnOtherConnection()).as("not visible before the caller commits").isZero();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(countOnOtherConnection()).isEqualTo(1);

        recorder.record(SecurityEventType.LOGIN_FAILED, null, null);
        assertThat(countOnOtherConnection()).as("outside a transaction the insert commits on its own").isEqualTo(2);
    }

    private long countOnOtherConnection() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT count(*) FROM security_event")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    // ----- retention -----

    @Test
    void eventsAreKeptNinetyDaysAndNetworkKeysSevenDays() {
        insertAged(3, "91 days", true);
        insertAged(4, "89 days", true);
        insertAged(5, "8 days", true);
        insertAged(6, "6 days", true);
        insertAged(2, "91 days", false);

        maintenance.purgeNow();

        assertThat(count("occurred_at < now() - interval '90 days'")).as("older than 90 days").isZero();
        assertThat(count("true")).isEqualTo(4 + 5 + 6);
        assertThat(count("network_key IS NOT NULL")).as("only events younger than 7 days keep a key").isEqualTo(6);
        assertThat(count("network_key IS NOT NULL AND occurred_at > now() - interval '7 days'")).isEqualTo(6);
    }

    @Test
    void retentionRemovesAtMostTwentyBatchesPerRunAndFinishesOnTheNextRun() {
        insertAged(ROWS_PER_RUN + 5_000, "100 days", false);
        maintenance.purgeNow();
        assertThat(count("true")).as("bounded: one run deletes at most 20 batches of 5000").isEqualTo(5_000);
        maintenance.purgeNow();
        assertThat(count("true")).isZero();
    }

    @Test
    void networkKeyClearingIsBoundedTheSameWayAndKeepsTheEvents() {
        insertAged(ROWS_PER_RUN + 5_000, "10 days", true);
        maintenance.purgeNow();
        assertThat(count("network_key IS NOT NULL")).isEqualTo(5_000);
        maintenance.purgeNow();
        assertThat(count("network_key IS NOT NULL")).isZero();
        assertThat(count("true")).as("clearing a key never deletes the event").isEqualTo(ROWS_PER_RUN + 5_000);
    }

    @Test
    void theRetentionDefaultsAreTheApprovedValues() {
        assertThat(identity.events().retention()).isEqualTo(Duration.ofDays(90));
        assertThat(identity.events().networkKeyRetention()).isEqualTo(Duration.ofDays(7));
        assertThat(identity.events().batchSize()).isEqualTo(5000);
    }
}
