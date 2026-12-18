package app.buildloft.email;

import java.util.Map;

/**
 * A request to send one email.
 *
 * @param idempotencyKey a stable key for this logical message (for example {@code verify:<userId>:<tokenVersion>});
 *                       enqueuing the same key twice creates one message. At most 200 characters. It must not
 *                       contain the address or a token.
 * @param type           the message type, which selects the throttle counters and the notification rule
 * @param template       registered template id
 * @param recipient      the address. Kept only until the message is finished.
 * @param params         template values. Kept only until the message is finished. No CR, LF or NUL.
 * @param requesterKey   optional stable identifier of who asked (for example a network address or account id);
 *                       hashed with a secret before use and used for the per-requester limit
 */
public record EmailRequest(
        String idempotencyKey,
        MessageType type,
        String template,
        String recipient,
        Map<String, String> params,
        String requesterKey) {

    public EmailRequest(String idempotencyKey, MessageType type, String template, String recipient, Map<String, String> params) {
        this(idempotencyKey, type, template, recipient, params, null);
    }

    // The address, parameters and requester key must never reach a log line through string conversion.
    @Override
    public String toString() {
        return "EmailRequest[type=" + type + ", template=" + template + "]";
    }
}
