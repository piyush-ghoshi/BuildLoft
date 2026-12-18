package app.buildloft.email;

import app.buildloft.jobs.DeadJobListener;
import app.buildloft.jobs.ErrorSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** When a send job can never run again, the message is finished as FAILED and its address and parameters are removed. */
public class EmailDeadJobListener implements DeadJobListener {

    private static final Logger log = LoggerFactory.getLogger(EmailDeadJobListener.class);

    private final EmailRepository repository;
    private final EmailMetrics metrics;

    public EmailDeadJobListener(EmailRepository repository, EmailMetrics metrics) {
        this.repository = repository;
        this.metrics = metrics;
    }

    @Override
    public void onDead(long jobId, String type, String payloadJson) {
        if (!EmailService.JOB_TYPE.equals(type)) {
            return;
        }
        try {
            long messageId = EmailJobPayload.messageId(payloadJson);
            if (repository.finish(messageId, "FAILED", null)) {
                metrics.outcome("failed");
                log.warn("Email failed after its job died: messageId={}", messageId);
            }
        } catch (RuntimeException e) {
            log.warn("Could not finish email after its job died: {}", ErrorSanitizer.summarize(e));
        }
    }
}