package app.buildloft.jobs;

/** A failure that retrying cannot fix: the job goes to DEAD immediately. */
public class PermanentJobException extends RuntimeException {

    public PermanentJobException(String message) {
        super(message);
    }

    public PermanentJobException(String message, Throwable cause) {
        super(message, cause);
    }
}