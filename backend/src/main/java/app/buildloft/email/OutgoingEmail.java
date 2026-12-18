package app.buildloft.email;

/** What a sender receives. Exists only in memory for the duration of one send. */
public record OutgoingEmail(
        long messageId, String fromAddress, String fromName, String to, String subject, String text, String html) {

    // The address and body are deliberately left out so a stray log statement cannot leak them.
    @Override
    public String toString() {
        return "OutgoingEmail[messageId=" + messageId + "]";
    }
}