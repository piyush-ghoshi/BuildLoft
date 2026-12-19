package app.buildloft.identity.throttle;

import app.buildloft.email.EmailProperties;
import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.event.SecurityEventRecorder;
import app.buildloft.jobs.RetentionTask;
import java.time.Clock;
import java.time.Instant;
import java.util.function.IntSupplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Throttling, known networks and recovery grants (identity subtask 4), the startup check of the email allowances
 * (FR-ID-177) and the three retention tasks. Each retention task is its own {@link RetentionTask} bean, because the job
 * maintenance thread collects individual beans and runs them in bounded batches.
 */
@Configuration(proxyBeanMethods = false)
class ThrottleConfiguration {

    /** Refuses to start when an identity limit does not fit under its email cap (FR-ID-177). */
    @Bean
    EmailAllowancesValidator emailAllowancesValidator(IdentityProperties identity, EmailProperties email) {
        EmailAllowances.check(identity.throttle(), email.throttle());
        return new EmailAllowancesValidator();
    }

    @Bean
    NetworkKeyResolver networkKeyResolver(IdentityProperties identity) {
        return new NetworkKeyResolver(identity.network().hashSecret());
    }

    @Bean
    ThrottleRepository throttleRepository(JdbcClient jdbc) {
        return new ThrottleRepository(jdbc);
    }

    @Bean
    KnownNetworks knownNetworks(JdbcClient jdbc, IdentityProperties identity) {
        return new KnownNetworks(jdbc, identity.throttle().knownNetworksPerAccount(), identity.throttle().knownNetworkRetention());
    }

    @Bean
    RecoveryGrants recoveryGrants(JdbcClient jdbc, IdentityProperties identity) {
        return new RecoveryGrants(jdbc, identity.recovery(), identity.cookie());
    }

    @Bean
    ThrottleService throttleService(EmailAllowancesValidator validated, ThrottleRepository repository,
            KnownNetworks knownNetworks, RecoveryGrants grants, SecurityEventRecorder events, IdentityProperties identity) {
        return new ThrottleService(repository, knownNetworks, grants, events, identity.throttle(), Clock.systemUTC());
    }

    /** Counter rows are needed for their own window and the next one; kept two of the longest windows. */
    @Bean
    RetentionTask authThrottleRetention(ThrottleRepository repository, IdentityProperties identity) {
        IdentityProperties.Throttle throttle = identity.throttle();
        return task("auth-throttle", throttle.batchSize(), () -> repository.deleteStartedBefore(
                Instant.now().minus(throttle.longestWindow().multipliedBy(2)), throttle.batchSize()));
    }

    /** Known networks are kept 7 days after their last successful login. */
    @Bean
    RetentionTask knownNetworkRetention(KnownNetworks knownNetworks, IdentityProperties identity) {
        int batch = identity.throttle().batchSize();
        return task("known-network", batch, () -> knownNetworks.deleteExpired(batch));
    }

    /** Recovery grants are kept 1 day after they expired. */
    @Bean
    RetentionTask recoveryGrantRetention(RecoveryGrants grants, IdentityProperties identity) {
        int batch = identity.throttle().batchSize();
        return task("recovery-grant", batch, () -> grants.deleteExpired(batch));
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

    /** Marker so the startup check above is a bean (and therefore runs) without exposing anything. */
    static final class EmailAllowancesValidator {}
}
