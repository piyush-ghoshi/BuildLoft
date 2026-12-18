package app.buildloft.email;

/** The default provider ("none"): sends nothing, anywhere. Safe for development and staging (SEC-EMAIL-005). */
public final class NoEmailSender implements EmailSender {

    @Override
    public SendResult send(OutgoingEmail email) {
        throw new IllegalStateException("provider none must never be asked to send");
    }

    @Override
    public boolean delivers() {
        return false;
    }
}