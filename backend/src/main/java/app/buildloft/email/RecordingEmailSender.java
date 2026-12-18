package app.buildloft.email;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory sender for tests: keeps every message and can be told to fail or to be slow. Refused in
 * production. It is in the main source tree so tests of later tasks (identity, notifications) can use it.
 */
public final class RecordingEmailSender implements EmailSender {

    private final List<OutgoingEmail> sent = new CopyOnWriteArrayList<>();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int temporaryFailures;
    private volatile boolean permanentFailure;
    private volatile Duration delay = Duration.ZERO;

    @Override
    public SendResult send(OutgoingEmail email) throws EmailSendException {
        calls.incrementAndGet();
        Duration d = delay;
        if (!d.isZero()) {
            try {
                Thread.sleep(d.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new EmailSendException.Temporary("interrupted", e);
            }
        }
        if (permanentFailure) {
            throw new EmailSendException.Permanent("550 mailbox unavailable", null);
        }
        if (temporaryFailures > 0) {
            temporaryFailures--;
            throw new EmailSendException.Temporary("421 try again later", null);
        }
        sent.add(email);
        return new SendResult("rec-" + email.messageId());
    }

    public List<OutgoingEmail> sent() {
        return List.copyOf(sent);
    }

    /** How many times the sender was called, including failed calls. */
    public int calls() {
        return calls.get();
    }

    public void failNextWithTemporary(int times) {
        this.temporaryFailures = times;
    }

    public void failPermanently(boolean value) {
        this.permanentFailure = value;
    }

    public void delay(Duration value) {
        this.delay = value;
    }

    public void reset() {
        sent.clear();
        calls.set(0);
        temporaryFailures = 0;
        permanentFailure = false;
        delay = Duration.ZERO;
    }
}