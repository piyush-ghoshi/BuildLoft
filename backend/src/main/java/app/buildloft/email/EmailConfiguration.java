package app.buildloft.email;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.jobs.DeadJobListener;
import app.buildloft.jobs.JobHandler;
import app.buildloft.jobs.JobQueue;
import app.buildloft.jobs.JobsProperties;
import app.buildloft.jobs.RetentionTask;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EmailProperties.class)
class EmailConfiguration {

    /** Fails startup on an unsafe or incomplete configuration, naming every problem. */
    @Bean
    EmailSettingsValidator emailSettingsValidator(BuildloftProperties app, EmailProperties email, JobsProperties jobs) {
        EmailProductionGuard.check(app, email);
        if (email.provider() == EmailProperties.Provider.SMTP
                && jobs.lease().compareTo(email.totalSendTimeout().plusSeconds(30)) < 0) {
            throw new IllegalStateException("buildloft.jobs.lease must be at least the SMTP timeouts plus 30 s ("
                    + email.totalSendTimeout().plusSeconds(30) + ") so a send cannot outlive its lease");
        }
        return new EmailSettingsValidator();
    }

    @Bean
    EmailRepository emailRepository(JdbcClient jdbc) {
        return new EmailRepository(jdbc);
    }

    @Bean
    EmailHasher emailHasher(EmailProperties email) {
        return new EmailHasher(email.hashSecret());
    }

    @Bean
    CircuitBreaker emailCircuitBreaker(EmailProperties email) {
        return new CircuitBreaker(email.breaker().failureThreshold(), email.breaker().openDuration(), Clock.systemUTC());
    }

    @Bean
    EmailMetrics emailMetrics(ObjectProvider<MeterRegistry> registry, CircuitBreaker breaker) {
        return new EmailMetrics(registry.getIfAvailable(SimpleMeterRegistry::new), breaker);
    }

    @Bean
    EmailTemplates emailTemplates(ObjectProvider<EmailTemplate> templates) {
        return new EmailTemplates(templates.orderedStream().toList());
    }

    @Bean
    EmailTemplate systemTestTemplate() {
        return new SystemTestTemplate();
    }

    @Bean
    RecipientPolicy recipientPolicy(BuildloftProperties app, EmailProperties email) {
        return new RecipientPolicy(app.environment(), email.allowedRecipientDomains());
    }

    @Bean
    EmailSender emailSender(EmailProperties email) {
        return switch (email.provider()) {
            case NONE -> new NoEmailSender();
            case LOG -> new LoggingEmailSender();
            case RECORDING -> new RecordingEmailSender();
            case SMTP -> new SmtpEmailSender(email);
        };
    }

    @Bean
    EmailLinks emailLinks(BuildloftProperties app, EmailProperties email) {
        return new EmailLinks(email.linkBaseUrl() != null ? email.linkBaseUrl() : app.publicBaseUrl());
    }

    @Bean
    EmailService emailService(
            EmailRepository repository,
            JobQueue jobs,
            EmailProperties email,
            BuildloftProperties app,
            EmailHasher hasher,
            EmailTemplates templates,
            EmailMetrics metrics) {
        return new EmailService(repository, jobs, email, app, hasher, templates, metrics);
    }

    @Bean
    JobHandler sendEmailHandler(
            EmailRepository repository,
            EmailSender sender,
            EmailTemplates templates,
            RecipientPolicy policy,
            CircuitBreaker breaker,
            EmailProperties email,
            BuildloftProperties app,
            EmailMetrics metrics) {
        return new SendEmailHandler(repository, sender, templates, policy, breaker, email, app, metrics);
    }

    @Bean
    DeadJobListener emailDeadJobListener(EmailRepository repository, EmailMetrics metrics) {
        return new EmailDeadJobListener(repository, metrics);
    }

    @Bean
    RetentionTask emailStalePendingRetention(EmailRepository repository, EmailProperties email) {
        return EmailRetention.stalePending(repository, email.retention());
    }

    @Bean
    RetentionTask emailHashExpiryRetention(EmailRepository repository, EmailProperties email) {
        return EmailRetention.hashExpiry(repository, email.retention());
    }

    @Bean
    RetentionTask emailFinishedRetention(EmailRepository repository, EmailProperties email) {
        return EmailRetention.finished(repository, email.retention());
    }

    /** Marker so the startup check above is a bean (and therefore runs) without exposing anything. */
    static final class EmailSettingsValidator {}
}