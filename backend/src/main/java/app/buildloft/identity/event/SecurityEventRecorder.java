package app.buildloft.identity.event;

/**
 * Records security events (FR-ID-110). An event is a type, a time from the database clock, the account when known and
 * the network key when known; nothing else can be stored. The insert joins the caller's transaction when there is one,
 * so an event about a change commits or rolls back with that change; outside a transaction it commits on its own
 * (failure events, which have no transaction to join).
 */
public class SecurityEventRecorder {

    /** HMAC-SHA256 output length; the column check refuses anything else. */
    public static final int NETWORK_KEY_LENGTH = 32;

    private final SecurityEventRepository repository;

    public SecurityEventRecorder(SecurityEventRepository repository) {
        this.repository = repository;
    }

    /**
     * @param accountId the internal account identifier, or null when no account is known (for example a failed login
     *     for an unknown address)
     * @param networkKey the keyed hash of the client network (subtask 4), or null
     */
    public void record(SecurityEventType type, Long accountId, byte[] networkKey) {
        if (type == null) {
            throw new IllegalArgumentException("event type is required");
        }
        if (networkKey != null && networkKey.length != NETWORK_KEY_LENGTH) {
            throw new IllegalArgumentException("network key must be " + NETWORK_KEY_LENGTH + " bytes");
        }
        repository.insert(type, accountId, networkKey == null ? null : networkKey.clone());
    }
}
