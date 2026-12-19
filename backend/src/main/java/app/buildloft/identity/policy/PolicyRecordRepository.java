package app.buildloft.identity.policy;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * All SQL for policy records. Statements join the caller's transaction when there is one (sign-up and policy
 * acceptance write the records in the same transaction as the account change).
 */
public class PolicyRecordRepository {

    private final JdbcClient jdbc;

    public PolicyRecordRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Records one kind at one version. Returns false if the account already has that exact record. */
    public boolean record(long accountId, PolicyKind kind, String version) {
        return jdbc.sql("""
                        INSERT INTO policy_record (account_id, kind, version) VALUES (:account, :kind, :version)
                        ON CONFLICT (account_id, kind, version) DO NOTHING""")
                .param("account", accountId).param("kind", kind.name()).param("version", version)
                .update() == 1;
    }

    public List<PolicyRecord> findByAccount(long accountId) {
        return jdbc.sql("""
                        SELECT account_id, kind, version, recorded_at FROM policy_record
                         WHERE account_id = :account ORDER BY kind, recorded_at, version""")
                .param("account", accountId)
                .query((rs, n) -> new PolicyRecord(rs.getLong("account_id"), PolicyKind.valueOf(rs.getString("kind")),
                        rs.getString("version"), rs.getObject("recorded_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
