package app.buildloft.identity.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * All SQL for the account table. Each statement joins the caller's transaction when there is one and runs in
 * autocommit otherwise; the flows decide the boundaries (design "Flows": hash first, then one short transaction).
 * Times come from the database clock. Later subtasks add the state changes (verification, reset, deletion) together
 * with their locking rules.
 */
public class AccountRepository {

    private static final String COLUMNS = """
            id, email_normalized, email_delivery, password_hash, state, email_verified_at, unverified_delete_at, expiry_warned_at,
            policy_acceptance_pending, credentials_version, created_at, updated_at""";

    private final JdbcClient jdbc;

    public AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Creates an active, unverified account whose deletion time is fixed now as the database time plus
     * {@code unverifiedExpiry} (FR-ID-016). Returns the new identifier, or empty when the address already has an
     * account: the unique constraint decides, so two concurrent calls for one address create exactly one row
     * (FR-ID-002).
     *
     * <p>The delivery address stored is the casing of the insert that created the row. A losing insert, in any casing,
     * changes nothing: the existing delivery address is kept (DEC-027).
     *
     * @param email both forms of the address, from {@link AccountEmail#parse}
     * @param passwordHash the encoded hash, or null
     */
    public Optional<Long> insertUnverified(AccountEmail email, String passwordHash, Duration unverifiedExpiry) {
        if (email == null) {
            throw new IllegalArgumentException("address required");
        }
        if (unverifiedExpiry == null || unverifiedExpiry.isNegative() || unverifiedExpiry.isZero()) {
            throw new IllegalArgumentException("unverified expiry must be positive");
        }
        return jdbc.sql("""
                        INSERT INTO account (email_normalized, email_delivery, password_hash, unverified_delete_at)
                        VALUES (:email, :delivery, :hash, now() + make_interval(secs => :expiry))
                        ON CONFLICT (email_normalized) DO NOTHING
                        RETURNING id""")
                .param("email", email.normalized())
                .param("delivery", email.delivery())
                .param("hash", passwordHash)
                .param("expiry", unverifiedExpiry.toMillis() / 1000.0)
                .query(Long.class)
                .optional();
    }

    public Optional<Account> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM account WHERE id = :id")
                .param("id", id).query(AccountRepository::map).optional();
    }

    /**
     * Finds the account by the normalized form, so any letter case of the address finds it. Messages for the result
     * go to {@link Account#emailDelivery()}, never to {@code email.delivery()} of the lookup (DEC-027).
     */
    public Optional<Account> findByEmail(AccountEmail email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM account WHERE email_normalized = :email")
                .param("email", email.normalized()).query(AccountRepository::map).optional();
    }

    private static Account map(ResultSet rs, int row) throws SQLException {
        return new Account(
                rs.getLong("id"),
                rs.getString("email_normalized"),
                rs.getString("email_delivery"),
                rs.getString("password_hash"),
                AccountState.valueOf(rs.getString("state")),
                instant(rs, "email_verified_at"),
                instant(rs, "unverified_delete_at"),
                instant(rs, "expiry_warned_at"),
                rs.getBoolean("policy_acceptance_pending"),
                rs.getLong("credentials_version"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
