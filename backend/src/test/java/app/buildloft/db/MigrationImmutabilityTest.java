package app.buildloft.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.support.PostgresTestConfig;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Applied migrations are append-only (docs and tech rules). Flyway enforces this by comparing the
 * checksum of each applied script with the file on disk. This test proves the guard is active by
 * simulating an edited script in an isolated schema, so other tests are not affected.
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class MigrationImmutabilityTest {

    private static final String SCHEMA = "migration_guard_test";

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void dropSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    private Flyway flyway() {
        return Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .load();
    }

    @Test
    void editingAnAppliedMigrationFailsValidation() {
        Flyway flyway = flyway();
        flyway.migrate();
        flyway.validate();

        // Simulate someone editing V1 after it was applied: its recorded checksum no longer matches.
        jdbc.update("UPDATE " + SCHEMA + ".flyway_schema_history SET checksum = checksum + 1 WHERE version = '1'");

        assertThatThrownBy(() -> flyway().migrate()).isInstanceOf(FlywayValidateException.class);
    }

    @Test
    void cleanIsDisabledByDefault() {
        Flyway flyway = flyway();
        flyway.migrate();
        assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();
        assertThatThrownBy(flyway::clean).hasMessageContaining("clean");
    }
}
