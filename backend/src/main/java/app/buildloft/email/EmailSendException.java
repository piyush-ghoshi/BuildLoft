package app.buildloft.email;

/** Base for provider failures. Use the two subclasses. */
public abstract class EmailSendException extends Exception {

    protected EmailSendException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The provider rejected the message for good (invalid mailbox, policy). Do not retry. */
    public static final class Permanent extends EmailSendException {
        public Permanent(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** A temporary problem (timeout, connection error, 4xx, authentication). Retry later. */
    public static final class Temporary extends EmailSendException {
        public Temporary(String message, Throwable cause) {
            super(message, cause);
        }
    }
}