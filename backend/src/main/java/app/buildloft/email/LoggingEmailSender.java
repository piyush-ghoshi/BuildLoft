package app.buildloft.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development sender that writes one line per message with the message id only. It never logs the address,
 * subject, body or links, because a verification link in a log is a credential. Refused in production.
 */
public final class LoggingEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);

    @Override
    public SendResult send(OutgoingEmail email) {
        log.info("Email not delivered (logging provider): messageId={}", email.messageId());
        return new SendResult("log-" + email.messageId());
    }
}