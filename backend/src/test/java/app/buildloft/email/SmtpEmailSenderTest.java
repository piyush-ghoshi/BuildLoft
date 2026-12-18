package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.net.SocketTimeoutException;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

/** FR-EMAIL-009: 5xx and bad-address failures are permanent, everything else is temporary; no server text is kept. */
class SmtpEmailSenderTest {

    @Test
    void aFiveHundredReplyForAnAddressIsPermanentAndDoesNotKeepTheServerText() throws AddressException {
        SMTPAddressFailedException cause = new SMTPAddressFailedException(
                new InternetAddress("victim@example.com"), "RCPT TO", 550, "5.1.1 victim@example.com does not exist");
        EmailSendException e = SmtpEmailSender.classify(new MailSendException("failed", new SendFailedException("x", cause)));
        assertThat(e).isInstanceOf(EmailSendException.Permanent.class);
        assertThat(e.getMessage()).contains("550").doesNotContain("victim").doesNotContain("example.com");
    }

    @Test
    void aFiveHundredReplyToTheMessageIsPermanent() throws AddressException {
        SMTPSendFailedException cause = new SMTPSendFailedException("DATA", 554, "5.7.1 rejected as spam", null, null, null, null);
        assertThat(SmtpEmailSender.classify(new MailSendException("failed", cause))).isInstanceOf(EmailSendException.Permanent.class);
    }

    @Test
    void aFourHundredReplyIsTemporary() throws AddressException {
        SMTPAddressFailedException cause = new SMTPAddressFailedException(
                new InternetAddress("a@example.com"), "RCPT TO", 451, "4.3.0 try later");
        assertThat(SmtpEmailSender.classify(new MailSendException("failed", cause))).isInstanceOf(EmailSendException.Temporary.class);
    }

    @Test
    void timeoutsAndConnectionErrorsAreTemporary() {
        assertThat(SmtpEmailSender.classify(new MailSendException("t", new MessagingException("x", new SocketTimeoutException("read timed out")))))
                .isInstanceOf(EmailSendException.Temporary.class);
        assertThat(SmtpEmailSender.classify(new RuntimeException("connection reset"))).isInstanceOf(EmailSendException.Temporary.class);
    }

    @Test
    void invalidAddressesReportedByTheServerArePermanent() throws AddressException {
        SendFailedException f = new SendFailedException("bad", null, null, null, new jakarta.mail.Address[] {new InternetAddress("a@example.com")});
        assertThat(SmtpEmailSender.classify(new MailSendException("failed", f))).isInstanceOf(EmailSendException.Permanent.class);
    }

    @Test
    void theTemporaryMessageNamesTheExceptionTypeOnly() {
        EmailSendException e = SmtpEmailSender.classify(new RuntimeException("550 secret@example.com mailbox gone"));
        assertThat(e.getMessage()).doesNotContain("secret").contains("RuntimeException");
    }
}