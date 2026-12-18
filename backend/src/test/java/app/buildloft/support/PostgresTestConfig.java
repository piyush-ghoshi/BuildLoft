package app.buildloft.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real PostgreSQL for tests (constraints, transactions, migrations). Import into any test that
 * starts a full application context. The container is shared by all tests in one JVM run.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfig {

    /** Keep in sync with docker-compose.yml. */
    public static final String POSTGRES_IMAGE = "postgres:18";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }
}
