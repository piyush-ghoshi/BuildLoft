package app.buildloft.jobs;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JobsProperties.class)
class JobsConfiguration {

    @Bean
    JobMetrics jobMetrics(ObjectProvider<MeterRegistry> registry) {
        return new JobMetrics(registry.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Bean
    JdbcJobRepository jdbcJobRepository(JdbcClient jdbc, JobsProperties properties, JobMetrics metrics) {
        return new JdbcJobRepository(jdbc, properties, metrics);
    }

    @Bean
    BackoffPolicy backoffPolicy(JobsProperties properties) {
        return new BackoffPolicy(properties.retry(), ThreadLocalRandom::current);
    }

    @Bean
    JobWorker jobWorker(
            JdbcJobRepository repository,
            ObjectProvider<JobHandler> handlers,
            JobsProperties properties,
            BackoffPolicy backoff,
            JobMetrics metrics,
            ObjectProvider<DeadJobListener> deadListeners,
            DataSource dataSource) {
        // Workers hold a connection only while claiming or recording, but they must never starve web requests.
        if (dataSource instanceof HikariDataSource hikari
                && properties.workerThreads() + 2 > hikari.getMaximumPoolSize()) {
            throw new IllegalStateException("buildloft.jobs.worker-threads (" + properties.workerThreads()
                    + ") plus 2 must not exceed the database pool size (" + hikari.getMaximumPoolSize() + ")");
        }
        return new JobWorker(repository, handlers.orderedStream().toList(), properties, backoff, metrics,
                deadListeners.orderedStream().toList());
    }

    @Bean
    JobMaintenance jobMaintenance(
            JdbcJobRepository repository,
            JobWorker worker,
            JobMetrics metrics,
            JobsProperties properties,
            ObjectProvider<RetentionTask> tasks) {
        return new JobMaintenance(repository, worker, metrics, properties, tasks.orderedStream().toList());
    }

    @Bean
    RetentionTask succeededJobRetention(JdbcJobRepository repository, JobsProperties properties) {
        return JobRetention.of("SUCCEEDED", properties.retention().succeeded(), repository, properties.retention().batchSize());
    }

    @Bean
    RetentionTask deadJobRetention(JdbcJobRepository repository, JobsProperties properties) {
        return JobRetention.of("DEAD", properties.retention().dead(), repository, properties.retention().batchSize());
    }

    @Bean
    JobsHealthIndicator jobsHealthIndicator(JobWorker worker) {
        return new JobsHealthIndicator(worker);
    }
}