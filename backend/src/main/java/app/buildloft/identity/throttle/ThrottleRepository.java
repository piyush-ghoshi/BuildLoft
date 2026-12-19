package app.buildloft.identity.throttle;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * All SQL for {@code auth_throttle}. Each method is one statement, called outside any transaction by
 * {@link ThrottleService}, so it commits at once and holds its row lock for the duration of one statement. Window
 * starts are passed in, never computed from the database clock, so tests can place requests at exact instants.
 */
public class ThrottleRepository {

    private final JdbcClient jdbc;

    public ThrottleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Counts one admitted request in {@code current} if this window's count plus the {@code previous} window's count is
     * below {@code limit}. Returns the new count of {@code current}, or empty when the request is refused (nothing is
     * written then).
     *
     * <p>Exact under concurrency within a window: a new row is inserted only when the previous window leaves room, and
     * a conflicting insert becomes an update that PostgreSQL re-evaluates against the latest committed row after
     * taking its lock, so concurrent requests for one key are counted one at a time.
     */
    public Optional<Counts> admit(String scope, byte[] key, Instant current, Instant previous, int limit) {
        return jdbc.sql("""
                        INSERT INTO auth_throttle AS t (scope, key, window_start, count)
                        SELECT :scope, :key, :current, 1
                         WHERE (SELECT coalesce(max(p.count), 0) FROM auth_throttle p
                                 WHERE p.scope = :scope AND p.key = :key AND p.window_start = :previous) < :limit
                        ON CONFLICT (scope, key, window_start) DO UPDATE SET count = t.count + 1
                         WHERE t.count + (SELECT coalesce(max(p.count), 0) FROM auth_throttle p
                                           WHERE p.scope = :scope AND p.key = :key AND p.window_start = :previous) < :limit
                        RETURNING t.count, (SELECT coalesce(max(p.count), 0) FROM auth_throttle p
                                             WHERE p.scope = :scope AND p.key = :key AND p.window_start = :previous)""")
                .param("scope", scope).param("key", key).param("current", ts(current)).param("previous", ts(previous))
                .param("limit", limit)
                .query((rs, n) -> new Counts(rs.getInt(1), rs.getInt(2))).optional();
    }

    /** The count of the current window and of the previous one. */
    public record Counts(int current, int previous) {

        public long sum() {
            return (long) current + previous;
        }
    }

    /** Takes back one admission counted in {@code current} (when a later layer of the same request refused it). */
    public void release(String scope, byte[] key, Instant current) {
        jdbc.sql("""
                        UPDATE auth_throttle SET count = count - 1
                         WHERE scope = :scope AND key = :key AND window_start = :current AND count > 0""")
                .param("scope", scope).param("key", key).param("current", ts(current)).update();
    }

    /**
     * Counts a failure in {@code current} without any limit (failure limits are checked before the attempt, by
     * {@link #counts}). Returns the counts after the increment.
     */
    public Counts increment(String scope, byte[] key, Instant current, Instant previous) {
        return jdbc.sql("""
                        INSERT INTO auth_throttle AS t (scope, key, window_start, count) VALUES (:scope, :key, :current, 1)
                        ON CONFLICT (scope, key, window_start) DO UPDATE SET count = t.count + 1
                        RETURNING t.count, (SELECT coalesce(max(p.count), 0) FROM auth_throttle p
                                             WHERE p.scope = :scope AND p.key = :key AND p.window_start = :previous)""")
                .param("scope", scope).param("key", key).param("current", ts(current)).param("previous", ts(previous))
                .query((rs, n) -> new Counts(rs.getInt(1), rs.getInt(2))).single();
    }

    /** The counts of the current and the previous window (0 for a missing row). */
    public Counts counts(String scope, byte[] key, Instant current, Instant previous) {
        int[] result = new int[2];
        jdbc.sql("""
                        SELECT window_start, count FROM auth_throttle
                         WHERE scope = :scope AND key = :key AND window_start IN (:current, :previous)""")
                .param("scope", scope).param("key", key).param("current", ts(current)).param("previous", ts(previous))
                .query(rs -> {
                    Instant start = rs.getObject(1, OffsetDateTime.class).toInstant();
                    result[start.equals(current) ? 0 : 1] = rs.getInt(2);
                });
        return new Counts(result[0], result[1]);
    }

    /** Deletes at most {@code batch} rows whose window started before {@code cutoff}. */
    public int deleteStartedBefore(Instant cutoff, int batch) {
        return jdbc.sql("""
                        DELETE FROM auth_throttle
                         WHERE ctid = ANY(ARRAY(SELECT ctid FROM auth_throttle WHERE window_start < :cutoff LIMIT :batch))""")
                .param("cutoff", ts(cutoff)).param("batch", batch).update();
    }

    private static OffsetDateTime ts(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
