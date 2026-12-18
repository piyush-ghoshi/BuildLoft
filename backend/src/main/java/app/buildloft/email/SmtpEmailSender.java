package app.buildloft.email;

import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.util.Properties;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * Sends through any SMTP server (Mailpit locally, a real provider later). STARTTLS is required unless
 * configured off, and every timeout is set so a stuck server cannot hold a worker forever. Error text from
 * the server is never copied into exceptions, because servers echo the recipient address.
 */
public final class SmtpEmailSender implements EmailSender {

    private final JavaMailSenderImpl mail;

    public SmtpEmailSender(EmailProperties properties) {
        EmailProperties.Smtp smtp = properties.smtp();
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(smtp.host());
        sender.setPort(smtp.port());
        sender.setDefaultEncoding("UTF-8");
        Properties p = sender.getJavaMailProperties();
        p.put("mail.transport.protocol", "smtp");
        p.put("mail.smtp.connectiontimeout", String.valueOf(smtp.connectTimeout().toMillis()));
        p.put("mail.smtp.timeout", String.valueOf(smtp.readTimeout().toMillis()));
        p.put("mail.smtp.writetimeout", String.valueOf(smtp.writeTimeout().toMillis()));
        p.put("mail.smtp.starttls.enable", String.valueOf(smtp.starttls()));
        p.put("mail.smtp.starttls.required", String.valueOf(smtp.starttls()));
        if (smtp.username() != null && !smtp.username().isBlank()) {
            sender.setUsername(smtp.username());
            sender.setPassword(smtp.password());
            p.put("mail.smtp.auth", "true");
        }
        this.mail = sender;
    }

    @Override
    public SendResult send(OutgoingEmail email) throws EmailSendException {
        try {
            MimeMessage message = mail.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(email.fromAddress(), email.fromName() == null ? "" : email.fromName());
            helper.setTo(email.to());
            helper.setSubject(email.subject());
            helper.setText(email.text(), email.html());
            message.addHeader("X-BuildLoft-Message-Id", Long.toString(email.messageId()));
            mail.send(message);
            String id = message.getMessageID();
            return new SendResult(id == null ? "smtp-" + email.messageId() : id);
        } catch (MailAuthenticationException e) {
            throw new EmailSendException.Temporary("SMTP authentication failed", null);
        } catch (MailParseException e) {
            throw new EmailSendException.Permanent("message could not be built", null);
        } catch (MailException e) {
            throw classify(e);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new EmailSendException.Permanent("message could not be built", null);
        }
    }

    /** 5xx replies and invalid-address failures are permanent; everything else (timeouts, 4xx, connection errors) is temporary. */
    static EmailSendException classify(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SMTPAddressFailedException a && a.getReturnCode() >= 500) {
                return new EmailSendException.Permanent("SMTP " + a.getReturnCode() + " address rejected", null);
            }
            if (t instanceof SMTPSendFailedException s && s.getReturnCode() >= 500) {
                return new EmailSendException.Permanent("SMTP " + s.getReturnCode() + " rejected", null);
            }
            if (t instanceof SendFailedException f && f.getInvalidAddresses() != null && f.getInvalidAddresses().length > 0) {
                return new EmailSendException.Permanent("recipient address rejected", null);
            }
            if (t == t.getCause()) {
                break;
            }
        }
        return new EmailSendException.Temporary("SMTP send failed: " + error.getClass().getSimpleName(), null);
    }
}