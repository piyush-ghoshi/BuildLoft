package app.buildloft.identity.event;

import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** All SQL for security events. Retention statements are single autocommit statements bounded by a batch size. */
public class SecurityEventRepository {

    private final JdbcClient jdbc;

    public SecurityEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(SecurityEventType type, Long accountId, byte[] networkKey) {
        jdbc.sql("INSERT INTO security_event (event_type, account_id, network_key) VALUES (:type, :account, :key)")
                .param("type", type.name()).param("account", accountId).param("key", networkKey).update();
    }

    /** Deletes at most {@code batch} events older than {@code age}. */
    public int deleteOlderThan(Duration age, int batch) {
        return jdbc.sql("""
                        DELETE FROM security_event
                         WHERE id = ANY(ARRAY(SELECT id FROM security_event
                                               WHERE occurred_at < now() - make_interval(secs => :age)
                                               LIMIT :batch))""")
                .param("age", age.toMillis() / 1000.0).param("batch", batch).update();
    }

    /** Clears the network key of at most {@code batch} events older than {@code age}; the events themselves stay. */
    public int clearNetworkKeys(Duration age, int batch) {
        return jdbc.sql("""
                        UPDATE security_event SET network_key = NULL
                         WHERE id = ANY(ARRAY(SELECT id FROM security_event
                                               WHERE network_key IS NOT NULL
                                                 AND occurred_at < now() - make_interval(secs => :age)
                                               LIMIT :batch))""")
                .param("age", age.toMillis() / 1000.0).param("batch", batch).update();
    }
}
