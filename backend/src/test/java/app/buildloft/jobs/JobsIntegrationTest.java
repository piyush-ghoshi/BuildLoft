package app.buildloft.jobs;

import app.buildloft.support.PostgresTestConfig;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Full application context on a real PostgreSQL. The worker is not auto-started (enabled=false): tests
 * build their own {@link JobWorker} so each test controls threads, leases and handlers. Tests that use this
 * annotation share one context, so they must clean the tables they use.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.jobs.worker-threads=8",
        "buildloft.jobs.lease=4s",
        "buildloft.jobs.shutdown-grace=1s",
        "buildloft.jobs.poll-interval=100ms"
})
@Import(PostgresTestConfig.class)
public @interface JobsIntegrationTest {}