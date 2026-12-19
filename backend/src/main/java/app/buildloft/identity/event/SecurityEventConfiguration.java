package app.buildloft.identity.event;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.jobs.RetentionTask;
import java.time.Duration;
import java.util.function.IntSupplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Event storage and its two retention tasks (FR-ID-111). Each task is its own {@link RetentionTask} bean, because the
 * job maintenance thread collects individual beans; it runs them in bounded batches.
 */
@Configuration(proxyBeanMethods = false)
class SecurityEventConfiguration {

    @Bean
    SecurityEventRepository securityEventRepository(JdbcClient jdbc) {
        return new SecurityEventRepository(jdbc);
    }

    @Bean
    SecurityEventRecorder securityEventRecorder(SecurityEventRepository repository) {
        return new SecurityEventRecorder(repository);
    }

    /** Clears network keys after 7 days by default. */
    @Bean
    RetentionTask securityEventNetworkKeyRetention(SecurityEventRepository repository, IdentityProperties identity) {
        IdentityProperties.Events events = identity.events();
        Duration age = events.networkKeyRetention();
        return task("security-event-network-key", events.batchSize(),
                () -> repository.clearNetworkKeys(age, events.batchSize()));
    }

    /** Deletes events after 90 days by default. */
    @Bean
    RetentionTask securityEventRetention(SecurityEventRepository repository, IdentityProperties identity) {
        IdentityProperties.Events events = identity.events();
        Duration age = events.retention();
        return task("security-event", events.batchSize(), () -> repository.deleteOlderThan(age, events.batchSize()));
    }

    private static RetentionTask task(String name, int batchSize, IntSupplier action) {
        return new RetentionTask() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public int purgeBatch() {
                return action.getAsInt();
            }

            @Override
            public int batchSize() {
                return batchSize;
            }
        };
    }
}
