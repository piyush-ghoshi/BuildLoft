package app.buildloft.identity.support;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.account.Account;
import app.buildloft.identity.account.AccountEmail;
import app.buildloft.identity.account.AccountRepository;
import app.buildloft.identity.policy.PolicyKind;
import app.buildloft.identity.policy.PolicyRecordRepository;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Test helper for later tasks (FR-ID-133): creates accounts in each state that authorization depends on. Skeleton:
 * there is no password and no sign-in yet. Subtask 3 adds a real password hash and subtask 6 adds "authenticate as".
 *
 * <p>The state changes here are direct SQL on purpose. The real flows (verification, reset, policy acceptance,
 * disabling) arrive with their own subtasks and rules; this helper only produces rows that satisfy the schema.
 */
public final class TestAccounts {

    /** The configured unverified lifetime arrives with subtask 7 (D-17: 30 days); the helper uses the same value. */
    public static final Duration UNVERIFIED_EXPIRY = Duration.ofDays(30);

    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final PolicyRecordRepository policies;
    private final IdentityProperties identity;

    public TestAccounts(JdbcClient jdbc, AccountRepository accounts, PolicyRecordRepository policies, IdentityProperties identity) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.policies = policies;
        this.identity = identity;
    }

    public static TestAccounts from(ApplicationContext context) {
        return new TestAccounts(context.getBean(JdbcClient.class), context.getBean(AccountRepository.class),
                context.getBean(PolicyRecordRepository.class), context.getBean(IdentityProperties.class));
    }

    /** A fresh address in a domain the email layer accepts outside production. */
    public static String uniqueEmail() {
        return "user-" + SEQUENCE.incrementAndGet() + "-" + System.nanoTime() + "@example.test";
    }

    /** Signed up, email not verified, current policies accepted: restricted until verification. */
    public Account unverified(String email) {
        long id = create(email);
        acceptCurrentPolicies(id);
        return reload(id);
    }

    /** Email verified, current policies accepted, active: unrestricted. */
    public Account verified(String email) {
        long id = create(email);
        acceptCurrentPolicies(id);
        markVerified(id);
        return reload(id);
    }

    /** Email verified but policy acceptance pending and no policy records (as after a pre-registration recovery). */
    public Account policyPending(String email) {
        long id = create(email);
        markVerified(id);
        jdbc.sql("UPDATE account SET policy_acceptance_pending = true, updated_at = now() WHERE id = :id").param("id", id).update();
        return reload(id);
    }

    /** Email verified, then disabled. */
    public Account disabled(String email) {
        long id = create(email);
        acceptCurrentPolicies(id);
        markVerified(id);
        jdbc.sql("UPDATE account SET state = 'DISABLED', updated_at = now() WHERE id = :id").param("id", id).update();
        return reload(id);
    }

    /**
     * Removes every account with its dependent rows (policy records, known networks, recovery grants), every security
     * event and every throttle counter. Tests sharing a context call this first.
     */
    public void deleteAll() {
        jdbc.sql("TRUNCATE auth_throttle, known_network, recovery_grant, security_event, policy_record, account RESTART IDENTITY")
                .update();
    }

    private long create(String email) {
        AccountEmail address = AccountEmail.parse(email).orElseThrow(() -> new IllegalArgumentException("not an address"));
        return accounts.insertUnverified(address, null, UNVERIFIED_EXPIRY)
                .orElseThrow(() -> new IllegalStateException("address already has an account"));
    }

    private void acceptCurrentPolicies(long id) {
        for (PolicyKind kind : PolicyKind.values()) {
            policies.record(id, kind, identity.policies().document(kind).version());
        }
    }

    private void markVerified(long id) {
        jdbc.sql("UPDATE account SET email_verified_at = now(), unverified_delete_at = NULL, updated_at = now() WHERE id = :id")
                .param("id", id).update();
    }

    private Account reload(long id) {
        return accounts.findById(id).orElseThrow();
    }
}
