package app.buildloft.email;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.jobs.ErrorSanitizer;
import app.buildloft.jobs.JobContext;
import app.buildloft.jobs.JobDeferredException;
import app.buildloft.jobs.JobHandler;
import app.buildloft.jobs.PermanentJobException;
import app.buildloft.jobs.RetryableJobException;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends one recorded message. It runs on a job worker with no transaction and no connection held while it
 * waits for the provider (FR-EMAIL-012).
 *
 * <p><b>Delivery is at least once.</b> If the process dies after the provider accepted a message and before
 * SENT is recorded, the retry sends it again. That window is a few milliseconds around one call and cannot be
 * closed without provider-side idempotency. Verification and reset emails are therefore designed so that a
 * second copy is harmless (the newest link replaces the older ones). Everything else here is idempotent: a
 * message that is already finished is skipped.
 */
public class SendEmailHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(SendEmailHandler.class);

    private final EmailRepository repository;
    private final EmailSender sender;
    private final EmailTemplates templates;
    private final RecipientPolicy policy;
    private final CircuitBreaker breaker;
    private final EmailProperties properties;
    private final BuildloftProperties app;
    private final EmailMetrics metrics;

    public SendEmailHandler(
            EmailRepository repository,
            EmailSender sender,
            EmailTemplates templates,
            RecipientPolicy policy,
            CircuitBreaker breaker,
            EmailProperties properties,
            BuildloftProperties app,
            EmailMetrics metrics) {
        this.repository = repository;
        this.sender = sender;
        this.templates = templates;
        this.policy = policy;
        this.breaker = breaker;
        this.properties = properties;
        this.app = app;
        this.metrics = metrics;
    }

    @Override
    public String type() {
        return EmailService.JOB_TYPE;
    }

    @Override
    public void handle(JobContext context) {
        long messageId;
        try {
            messageId = EmailJobPayload.messageId(context.payloadJson());
        } catch (RuntimeException e) {
            throw new PermanentJobException("email job payload is not valid");
        }
        Optional<EmailRepository.Stored> found = repository.find(messageId);
        if (found.isEmpty()) {
            throw new PermanentJobException("email message does not exist");
        }
        EmailRepository.Stored message = found.get();
        if (!"PENDING".equals(message.status())) {
            return; // already finished by an earlier run of this job
        }

        // A notification that was queued while the flag was on must not go out after it was switched off.
        if (message.type().category() == MessageType.Category.NOTIFICATION && !app.features().emailNotifications()) {
            finish(message, "SUPPRESSED", null);
            return;
        }
        if (!sender.delivers()) {
            finish(message, "SUPPRESSED", null);
            return;
        }
        if (!policy.allows(message.recipient())) {
            finish(message, "BLOCKED", null);
            return;
        }

        Duration pause = breaker.remainingPause();
        if (!pause.isZero()) {
            throw new JobDeferredException("email provider paused after repeated failures", pause);
        }

        boolean resultRecorded = false;
        try {
            EmailTemplate.RenderedEmail rendered = templates.require(message.template()).render(message.params());
            OutgoingEmail outgoing = new OutgoingEmail(message.id(), properties.fromAddress(), properties.fromName(),
                    message.recipient(), rendered.subject(), rendered.text(), rendered.html());
            SendResult result = sender.send(outgoing);
            breaker.recordSuccess();
            resultRecorded = true;
            finish(message, "SENT", result.providerMessageId());
        } catch (EmailSendException e) {
            resultRecorded = true;
            if (e instanceof EmailSendException.Permanent) {
                breaker.recordSuccess(); // the provider answered; it is not down
                finish(message, "FAILED", null);
                log.warn("Email rejected permanently: messageId={} reason={}", message.id(), ErrorSanitizer.sanitize(e.getMessage()));
            } else {
                breaker.recordTemporaryFailure();
                metrics.outcome("temporary_failure");
                throw new RetryableJobException("email provider failed temporarily: " + e.getMessage());
            }
        } finally {
            if (!resultRecorded) {
                breaker.releaseProbe();
            }
        }
    }

    private void finish(EmailRepository.Stored message, String status, String providerId) {
        if (repository.finish(message.id(), status, providerId)) {
            metrics.outcome(status.toLowerCase(java.util.Locale.ROOT));
            log.info("Email finished: messageId={} outcome={}", message.id(), status);
        }
    }
}