package app.buildloft.identity.throttle;

import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Networks an account logged in from successfully (FR-ID-073, design "Known networks"). During protected mode a login
 * from a known network continues under the per-pair failure limit. At most {@code limit} networks per account are
 * kept (the least recently used one is dropped), each for {@code retention} after its last successful login. Every
 * method joins the caller's transaction when there is one, so the login and reset flows decide the boundaries.
 * Times come from the database clock.
 */
public class KnownNetworks {

    private final JdbcClient jdbc;
    private final int limit;
    private final Duration retention;

    public KnownNetworks(JdbcClient jdbc, int limit, Duration retention) {
        this.jdbc = jdbc;
        this.limit = limit;
        this.retention = retention;
    }

    /** Records a successful login from {@code networkKey} and drops the oldest networks beyond the limit. */
    public void recordSuccess(long accountId, byte[] networkKey) {
        requireKey(networkKey);
        jdbc.sql("""
                        INSERT INTO known_network (account_id, network_key, last_success_at) VALUES (:account, :key, now())
                        ON CONFLICT (account_id, network_key) DO UPDATE SET last_success_at = now()""")
                .param("account", accountId).param("key", networkKey).update();
        jdbc.sql("""
                        DELETE FROM known_network
                         WHERE account_id = :account
                           AND network_key NOT IN (SELECT network_key FROM known_network WHERE account_id = :account
                                                    ORDER BY last_success_at DESC, network_key LIMIT :limit)""")
                .param("account", accountId).param("limit", limit).update();
    }

    /** True when the account logged in successfully from this network within the retention period. */
    public boolean isKnown(long accountId, byte[] networkKey) {
        requireKey(networkKey);
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM known_network
                                        WHERE account_id = :account AND network_key = :key
                                          AND last_success_at > now() - make_interval(secs => :retention))""")
                .param("account", accountId).param("key", networkKey).param("retention", (double) retention.toSeconds())
                .query(Boolean.class).single();
    }

    /** Forgets every network of the account (password reset and change, FR-ID-043). Returns how many were removed. */
    public int forgetAll(long accountId) {
        return jdbc.sql("DELETE FROM known_network WHERE account_id = :account").param("account", accountId).update();
    }

    /** Deletes at most {@code batch} networks whose last successful login is older than the retention period. */
    public int deleteExpired(int batch) {
        return jdbc.sql("""
                        DELETE FROM known_network
                         WHERE ctid = ANY(ARRAY(SELECT ctid FROM known_network
                                                 WHERE last_success_at < now() - make_interval(secs => :retention)
                                                 LIMIT :batch))""")
                .param("retention", (double) retention.toSeconds()).param("batch", batch).update();
    }

    private static void requireKey(byte[] networkKey) {
        if (networkKey == null || networkKey.length != NetworkKeyResolver.KEY_LENGTH) {
            throw new IllegalArgumentException("network key must be " + NetworkKeyResolver.KEY_LENGTH + " bytes");
        }
    }
}
