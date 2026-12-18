package app.buildloft.db;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.support.PostgresTestConfig;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Runs every migration against an empty real PostgreSQL, exactly as a fresh deployment would. */
@SpringBootTest
@Import(PostgresTestConfig.class)
class DatabaseMigrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void allMigrationsApplySuccessfullyOnEmptyDatabase() {
        List<Boolean> results = jdbc.queryForList(
                "SELECT success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank",
                Boolean.class);
        assertThat(results).isNotEmpty().doesNotContain(false);
    }

    @Test
    void baselineEnablesTrigramSearch() {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname = 'pg_trgm'", Integer.class);
        assertThat(count).isEqualTo(1);
        Double similarity = jdbc.queryForObject("SELECT similarity('buildloft', 'buildlofts')", Double.class);
        assertThat(similarity).isGreaterThan(0.5);
    }

    @Test
    void sessionTimeZoneIsUtcRegardlessOfHostZone() {
        assertThat(java.util.TimeZone.getDefault().getID()).isEqualTo("UTC");
        String zone = jdbc.queryForObject("SHOW TimeZone", String.class);
        assertThat(zone).isIn("UTC", "Etc/UTC");
    }

    @Test
    void runsOnTheExpectedPostgresMajorVersion() {
        String version = jdbc.queryForObject("SHOW server_version", String.class);
        assertThat(version).startsWith("18");
    }
}
