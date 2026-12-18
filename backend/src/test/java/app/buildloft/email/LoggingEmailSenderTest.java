package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.support.LogCapture;
import org.junit.jupiter.api.Test;

/** The logging provider (FR-EMAIL-002, SEC-EMAIL-001): one line with the message id, never the content. */
class LoggingEmailSenderTest {

    @Test
    void writesOnlyTheMessageIdAndNeverTheAddressSubjectBodyOrLink() throws Exception {
        OutgoingEmail mail = new OutgoingEmail(42, "noreply@example.test", "BuildLoft", "private.person@example.com",
                "Your private subject", "Open https://app.example.test/verify?token=SECRETTOKEN0123456789abcdef", "<p>html body</p>");
        try (LogCapture logs = LogCapture.of("")) {
            SendResult result = new LoggingEmailSender().send(mail);
            assertThat(result.providerMessageId()).isEqualTo("log-42");
            assertThat(logs.events()).hasSize(1);
            assertThat(logs.text()).contains("messageId=42")
                    .doesNotContain("private.person").doesNotContain("example.com").doesNotContain("private subject")
                    .doesNotContain("SECRETTOKEN").doesNotContain("html body").doesNotContain("noreply");
            assertThat(mail.toString()).doesNotContain("private.person").doesNotContain("SECRETTOKEN");
        }
    }

    @Test
    void onlyTheNoneProviderIsTreatedAsNotDelivering() {
        // It "sends" in the sense that the message is finished as SENT, so the flow can be exercised end to end locally.
        assertThat(new LoggingEmailSender().delivers()).isTrue();
        assertThat(new NoEmailSender().delivers()).isFalse();
    }
}
