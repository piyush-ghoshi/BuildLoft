package app.buildloft.email;

/** One way of delivering mail. Chosen by {@code buildloft.email.provider}; the application code never changes. */
public interface EmailSender {

    /** Sends one message or throws {@link EmailSendException.Permanent} or {@link EmailSendException.Temporary}. */
    SendResult send(OutgoingEmail email) throws EmailSendException;

    /** False for the sender that sends nothing, so the handler can finish the message as SUPPRESSED. */
    default boolean delivers() {
        return true;
    }
}