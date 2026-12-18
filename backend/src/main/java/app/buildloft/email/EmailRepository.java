package app.buildloft.email;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * All SQL for email messages. The recipient address and the template parameters exist in the database only
 * while a message is PENDING: every method that finishes a message clears both in the same statement, and a
 * table constraint refuses a terminal row that still holds them.
 */
public class EmailRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {};
    private static final String ACCEPTED = "('PENDING', 'SENT', 'FAILED', 'BLOCKED')";

    /** A pending message as the sender needs it. */
    public record Stored(long id, MessageType type, String template, String recipient, Map<String, String> params, String status) {

        // Never print the address or the parameters.
        @Override
        public String toString() {
            return "Stored[id=" + id + ", type=" + type + ", status=" + status + "]";
        }
    }

    private final JdbcClient jdbc;

    public EmailRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Serializes concurrent enqueues for one address and type until the surrounding transaction ends. */
    public void lock(long key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", key).query().singleValue();
    }

    public Optional<Long> findIdByKey(String idempotencyKey) {
        return jdbc.sql("SELECT id FROM email_message WHERE idempotency_key = :k").param("k", idempotencyKey)
                .query(Long.class).optional();
    }

    /** Inserts a PENDING message. Returns empty if the idempotency key already exists. */
    public Optional<Long> insertPending(String key, MessageType type, String template, String recipient,
            Map<String, String> params, byte[] recipientHash, byte[] requesterHash) {
        return jdbc.sql("""
                        INSERT INTO email_message (idempotency_key, message_type, category, template, recipient, params,
                                                   recipient_hash, requester_hash, status)
                        VALUES (:key, :type, :category, :template, :recipient, CAST(:params AS jsonb),
                                :recipientHash, :requesterHash, 'PENDING')
                        ON CONFLICT (idempotency_key) DO NOTHING
                        RETURNING id""")
                .param("key", key)
                .param("type", type.name())
                .param("category", type.category().name())
                .param("template", template)
                .param("recipient", recipient)
                .param("params", JSON.writeValueAsString(params))
                .param("recipientHash", recipientHash)
                .param("requesterHash", requesterHash)
                .query(Long.class)
                .optional();
    }

    /** Inserts a message that is already finished (SUPPRESSED or THROTTLED): no address, no parameters, no hashes. */
    public Optional<Long> insertFinished(String key, MessageType type, String template, String status) {
        return jdbc.sql("""
                        INSERT INTO email_message (idempotency_key, message_type, category, template, status, finished_at)
                        VALUES (:key, :type, :category, :template, :status, now())
                        ON CONFLICT (idempotency_key) DO NOTHING
                        RETURNING id""")
                .param("key", key)
                .param("type", type.name())
                .param("category", type.category().name())
                .param("template", template)
                .param("status", status)
                .query(Long.class)
                .optional();
    }

    public long countAcceptedForRecipient(byte[] hash, MessageType type) {
        return jdbc.sql("SELECT count(*) FROM email_message WHERE recipient_hash = :h AND message_type = :t"
                        + " AND created_at > now() - interval '1 hour' AND status IN " + ACCEPTED)
                .param("h", hash).param("t", type.name()).query(Long.class).single();
    }

    public long countAcceptedForRequester(byte[] hash, MessageType type) {
        return jdbc.sql("SELECT count(*) FROM email_message WHERE requester_hash = :h AND message_type = :t"
                        + " AND created_at > now() - interval '1 hour' AND status IN " + ACCEPTED)
                .param("h", hash).param("t", type.name()).query(Long.class).single();
    }

    public long countAcceptedGlobally(MessageType type) {
        return jdbc.sql("SELECT count(*) FROM email_message WHERE message_type = :t"
                        + " AND created_at > now() - interval '1 hour' AND status IN " + ACCEPTED)
                .param("t", type.name()).query(Long.class).single();
    }

    public Optional<Stored> find(long id) {
        return jdbc.sql("""
                        SELECT id, message_type, template, recipient, CAST(params AS text) AS params, status
                          FROM email_message WHERE id = :id""")
                .param("id", id)
                .query((rs, n) -> new Stored(
                        rs.getLong("id"),
                        MessageType.valueOf(rs.getString("message_type")),
                        rs.getString("template"),
                        rs.getString("recipient"),
                        rs.getString("params") == null ? Map.of() : JSON.readValue(rs.getString("params"), STRING_MAP),
                        rs.getString("status")))
                .optional();
    }

    /** Moves a PENDING message to a final state and removes the address and parameters. Returns false if it was not PENDING. */
    public boolean finish(long id, String status, String providerMessageId) {
        return jdbc.sql("""
                        UPDATE email_message
                           SET status = :status, provider_message_id = :provider, recipient = NULL, params = NULL, finished_at = now()
                         WHERE id = :id AND status = 'PENDING'""")
                .param("id", id)
                .param("status", status)
                .param("provider", providerMessageId == null ? null : providerMessageId.substring(0, Math.min(200, providerMessageId.length())))
                .update() == 1;
    }

    // ----- retention -----

    /** Finishes messages stuck in PENDING for longer than {@code age} (for example after a lost job) and scrubs them. */
    public int scrubStalePending(Duration age, int batch) {
        return jdbc.sql("""
                        UPDATE email_message
                           SET status = 'FAILED', recipient = NULL, params = NULL, finished_at = now()
                         WHERE id = ANY(ARRAY(SELECT id FROM email_message
                                               WHERE status = 'PENDING' AND created_at < now() - make_interval(secs => :age)
                                               LIMIT :batch))""")
                .param("age", age.toMillis() / 1000.0).param("batch", batch).update();
    }

    /** Removes the throttle hashes once the throttle window is long past. */
    public int clearExpiredHashes(Duration age, int batch) {
        return jdbc.sql("""
                        UPDATE email_message SET recipient_hash = NULL, requester_hash = NULL
                         WHERE id = ANY(ARRAY(SELECT id FROM email_message
                                               WHERE (recipient_hash IS NOT NULL OR requester_hash IS NOT NULL)
                                                 AND created_at < now() - make_interval(secs => :age)
                                               LIMIT :batch))""")
                .param("age", age.toMillis() / 1000.0).param("batch", batch).update();
    }

    public int deleteFinished(Duration age, int batch) {
        return jdbc.sql("""
                        DELETE FROM email_message
                         WHERE id = ANY(ARRAY(SELECT id FROM email_message
                                               WHERE finished_at IS NOT NULL AND finished_at < now() - make_interval(secs => :age)
                                               LIMIT :batch))""")
                .param("age", age.toMillis() / 1000.0).param("batch", batch).update();
    }
}