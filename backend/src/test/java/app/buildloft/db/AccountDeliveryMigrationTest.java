package app.buildloft.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.support.PostgresTestConfig;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V4 (DEC-027) on a database that already holds V3 accounts, as a deployed database would: existing rows are backfilled
 * from the lowercased form, the column becomes NOT NULL and the consistency check applies. Runs in an isolated schema so
 * other tests are not affected.
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class AccountDeliveryMigrationTest {

    private static final String SCHEMA = "delivery_migration_test";

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void dropSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(dataSource).schemas(SCHEMA).locations("classpath:db/migration").target(target).load();
    }

    @Test
    void existingAccountsAreBackfilledFromTheNormalizedFormAndTheColumnIsThenRequired() {
        flyway("3").migrate();
        jdbc.update("INSERT INTO " + SCHEMA + ".account (email_normalized, unverified_delete_at) VALUES"
                + " ('old.one+tag@example.org', now() + interval '30 days'), ('second@example.org', now() + interval '1 day')");

        flyway("4").migrate();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT email_normalized, email_delivery FROM " + SCHEMA + ".account ORDER BY id");
        assertThat(rows).extracting(r -> r.get("email_delivery"))
                .containsExactly("old.one+tag@example.org", "second@example.org");
        assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns WHERE table_schema = ?"
                + " AND table_name = 'account' AND column_name = 'email_delivery'", String.class, SCHEMA)).isEqualTo("NO");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO " + SCHEMA + ".account (email_normalized, unverified_delete_at)"
                + " VALUES ('third@example.org', now() + interval '1 day')"))
                .as("new rows must name their delivery address").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE " + SCHEMA + ".account SET email_delivery = 'other@example.org'"
                + " WHERE email_normalized = 'second@example.org'")).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE " + SCHEMA + ".account SET email_delivery = 'Second@example.org' WHERE email_normalized = 'second@example.org'");
    }
}
