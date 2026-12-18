package app.buildloft.email;

import app.buildloft.support.PostgresTestConfig;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Full application on a real PostgreSQL with the recording sender. The job worker is not auto-started, so each
 * test builds its own worker. Tests sharing this annotation share one context and must clean their tables.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.jobs.worker-threads=4",
        "buildloft.email.provider=recording",
        "buildloft.email.from-address=noreply@example.test",
        "buildloft.email.from-name=BuildLoft",
        "buildloft.email.hash-secret=integration-test-secret-0123456789abcdef"
})
@Import(PostgresTestConfig.class)
public @interface EmailIntegrationTest {}