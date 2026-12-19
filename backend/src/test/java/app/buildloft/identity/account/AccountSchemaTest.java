package app.buildloft.identity.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.policy.PolicyKind;
import app.buildloft.identity.policy.PolicyRecord;
import app.buildloft.identity.policy.PolicyRecordRepository;
import app.buildloft.identity.support.TestAccounts;
import app.buildloft.support.PostgresTestConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The account and policy-record schema on a real PostgreSQL: FR-ID-002 (case-insensitive uniqueness, concurrent
 * sign-ups), FR-ID-016 (fixed deletion time), FR-ID-113 (stored personal data), FR-ID-114 (separate policy records),
 * FR-ID-130 (CurrentAccount), FR-ID-133 (test helper), FR-ID-140 (columns, no role), FR-ID-141 (cascades) and
 * FR-ID-143 (appended migration).
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class AccountSchemaTest {

    @Autowired AccountRepository accounts;
    @Autowired PolicyRecordRepository policies;
    @Autowired IdentityProperties identity;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired ApplicationContext context;

    TestAccounts testAccounts;

    @BeforeEach
    void clean() {
        testAccounts = TestAccounts.from(context);
        testAccounts.deleteAll();
    }

    private static AccountEmail email(String raw) {
        return AccountEmail.parse(raw).orElseThrow();
    }

    private Optional<Long> insert(String raw) {
        return accounts.insertUnverified(email(raw), null, Duration.ofDays(30));
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    /** Direct insert; the delivery address is the same literal as the normalized one unless given. */
    private void rawInsert(String emailLiteral, String rest) {
        rawInsert(emailLiteral, emailLiteral, rest);
    }

    private void rawInsert(String emailLiteral, String deliveryLiteral, String rest) {
        jdbc.sql("INSERT INTO account (email_normalized, email_delivery, email_verified_at, unverified_delete_at, state,"
                + " credentials_version) VALUES (" + emailLiteral + ", " + deliveryLiteral + ", " + rest + ")").update();
    }

    // ----- uniqueness -----

    @Test
    void anAddressInAnyLetterCaseIsOneAccount() {
        assertThat(insert("student@example.org")).isPresent();
        for (String variant : new String[] {"Student@Example.org", "STUDENT@EXAMPLE.ORG", "student@EXAMPLE.org"}) {
            assertThat(insert(variant)).as(variant).isEmpty();
        }
        assertThat(count("account")).isEqualTo(1);
        assertThat(accounts.findByEmail(email("STUDENT@example.ORG"))).isPresent();
    }

    @Test
    void theDatabaseItselfRefusesDuplicatesAndAddressesThatAreNotInNormalForm() {
        rawInsert("'a@example.org'", "NULL, now() + interval '30 days', 'ACTIVE', 0");
        assertThatThrownBy(() -> rawInsert("'a@example.org'", "'A@example.org'", "NULL, now() + interval '30 days', 'ACTIVE', 0"))
                .isInstanceOf(DuplicateKeyException.class);
        String[] refused = {
                "'A@example.org'", // upper case: would bypass the unique constraint
                "'b@Example.org'",
                "'ü@example.org'", // not ASCII
                "' c@example.org'", // whitespace
                "'d @example.org'",
                "'@example.org'", // nothing before @
                "'nodomain'", // no @
                "'" + "x".repeat(243) + "@example.org'", // 255 characters
                "'ab'"};
        for (String value : refused) {
            assertThatThrownBy(() -> rawInsert(value, "NULL, now() + interval '30 days', 'ACTIVE', 0"))
                    .as(value).isInstanceOf(DataIntegrityViolationException.class);
        }
        rawInsert("'" + "x".repeat(242) + "@example.org'", "NULL, now() + interval '30 days', 'ACTIVE', 0"); // 254
        assertThat(count("account")).isEqualTo(2);
    }

    @Test
    void concurrentSignUpsForOneAddressCreateExactlyOneAccountWithTheWinnersDeliveryCasing() throws Exception {
        int threads = 16;
        // Four distinct local-part casings, so the stored delivery address identifies the winning insert.
        String[] variants = {"race@example.org", "Race@Example.org", "RACE@EXAMPLE.ORG", "rAcE@EXAMPLE.org"};
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Optional<Long>>> results = new ArrayList<>();
            List<String> submitted = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String variant = variants[i % variants.length];
                submitted.add(variant);
                // Each call in its own transaction, as a sign-up would run it.
                results.add(pool.submit(() -> {
                    start.await();
                    return transactions.execute(tx -> insert(variant));
                }));
            }
            start.countDown();
            List<Long> created = new ArrayList<>();
            List<String> winners = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Optional<Long> result = results.get(i).get(30, TimeUnit.SECONDS);
                if (result.isPresent()) {
                    created.add(result.get());
                    winners.add(submitted.get(i));
                }
            }
            assertThat(created).as("exactly one sign-up wins; the others see the conflict, not an error").hasSize(1);
            assertThat(count("account")).isEqualTo(1);
            Account stored = accounts.findById(created.get(0)).orElseThrow();
            assertThat(stored.emailNormalized()).isEqualTo("race@example.org");
            assertThat(stored.emailDelivery()).as("the delivery casing is the winning insert's; losers change nothing")
                    .isEqualTo(email(winners.get(0)).delivery());
        } finally {
            pool.shutdownNow();
        }
    }

    // ----- delivery address (DEC-027) -----

    @Test
    void aMixedCaseRegistrationKeepsItsDeliveryCasingAndIsFoundByAnyCasing() {
        long id = insert("Alice.Smith+CV@Example.ORG").orElseThrow();
        for (String lookup : new String[] {"alice.smith+cv@example.org", "ALICE.SMITH+CV@EXAMPLE.ORG", "Alice.Smith+CV@Example.ORG",
                "aLiCe.SmItH+cV@eXaMpLe.OrG"}) {
            Account found = accounts.findByEmail(email(lookup)).orElseThrow();
            assertThat(found.id()).as(lookup).isEqualTo(id);
            assertThat(found.emailDelivery()).as("messages go to the stored form, not the lookup " + lookup)
                    .isEqualTo("Alice.Smith+CV@example.org");
        }
        assertThat(accounts.findByEmail(email("alice.smith@example.org"))).as("plus tag is part of the address").isEmpty();
        assertThat(accounts.findByEmail(email("alicesmith+cv@example.org"))).as("dots are part of the address").isEmpty();
    }

    @Test
    void aLaterRegistrationInAnotherCasingDoesNotChangeTheDeliveryAddress() {
        long id = insert("Alice@x.org").orElseThrow();
        assertThat(insert("ALICE@x.org")).isEmpty();
        assertThat(insert("alice@X.ORG")).isEmpty();
        Account stored = accounts.findById(id).orElseThrow();
        assertThat(stored.emailDelivery()).isEqualTo("Alice@x.org");
        // A reset or resend typed as ALICE@x.org finds this account; its message goes to the stored address.
        assertThat(accounts.findByEmail(email("ALICE@x.org")).orElseThrow().emailDelivery()).isEqualTo("Alice@x.org");
    }

    @Test
    void noProviderSpecificTransformationIsApplied() {
        long gmail = insert("J.Doe+Jobs@GMail.com").orElseThrow();
        long dotless = insert("jdoe@gmail.com").orElseThrow();
        long plain = insert("j.doe@gmail.com").orElseThrow();
        assertThat(java.util.Set.of(gmail, dotless, plain)).as("dots and plus tags make distinct addresses").hasSize(3);
        assertThat(accounts.findById(gmail).orElseThrow().emailDelivery()).isEqualTo("J.Doe+Jobs@gmail.com");
        assertThat(accounts.findById(gmail).orElseThrow().emailNormalized()).isEqualTo("j.doe+jobs@gmail.com");
    }

    @Test
    void theDatabaseRefusesADeliveryAddressThatIsNotTheNormalizedOneInAnotherCase() {
        String rest = "NULL, now() + interval '30 days', 'ACTIVE', 0";
        String[] refused = {
                "'bob@example.org'", // another address
                "'Alice@Example.org'", // domain not lowercased
                "'alice@example.org '", // trailing space
                "'alıce@example.org'", // dotless i: not ASCII
                "'\u212Alice@example.org'", // Kelvin sign lowercases to k under Unicode rules: not ASCII
                "NULL"};
        for (String delivery : refused) {
            assertThatThrownBy(() -> rawInsert("'alice@example.org'", delivery, rest)).as(delivery)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> rawInsert("'kalice@example.org'", "'\u212Alice@example.org'", rest))
                .as("Kelvin sign against a k address").isInstanceOf(DataIntegrityViolationException.class);
        rawInsert("'alice@example.org'", "'ALICE@example.org'", rest);
        long id = jdbc.sql("SELECT id FROM account").query(Long.class).single();
        assertThatThrownBy(() -> jdbc.sql("UPDATE account SET email_delivery = 'eve@example.org' WHERE id = :id").param("id", id).update())
                .as("an update cannot redirect mail to another address").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(accounts.findById(id).orElseThrow().emailDelivery()).isEqualTo("ALICE@example.org");
    }

    // ----- checks -----

    @Test
    void anEmailVerifiedAccountHasNoDeletionTimeAndAnUnverifiedOneAlwaysHasOne() {
        assertThatThrownBy(() -> rawInsert("'v@example.org'", "now(), now() + interval '30 days', 'ACTIVE', 0"))
                .as("verified and scheduled for deletion").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> rawInsert("'u@example.org'", "NULL, NULL, 'ACTIVE', 0"))
                .as("unverified without a deletion time").isInstanceOf(DataIntegrityViolationException.class);
        long id = insert("w@example.org").orElseThrow();
        assertThatThrownBy(() -> jdbc.sql("UPDATE account SET email_verified_at = now() WHERE id = :id").param("id", id).update())
                .as("verifying must clear the deletion time in the same statement")
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.sql("UPDATE account SET email_verified_at = now(), unverified_delete_at = NULL WHERE id = :id").param("id", id).update();
        assertThat(accounts.findById(id).orElseThrow().emailVerified()).isTrue();
    }

    @Test
    void onlyTheTwoAccountStatesAndANonNegativeCredentialsVersionAreAccepted() {
        for (String state : new String[] {"ADMIN", "active", "DELETED", "''"}) {
            String literal = state.startsWith("'") ? state : "'" + state + "'";
            assertThatThrownBy(() -> rawInsert("'s@example.org'", "NULL, now() + interval '1 day', " + literal + ", 0"))
                    .as(state).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> rawInsert("'s@example.org'", "NULL, now() + interval '1 day', 'ACTIVE', -1"))
                .isInstanceOf(DataIntegrityViolationException.class);
        rawInsert("'s@example.org'", "NULL, now() + interval '1 day', 'DISABLED', 0");
        assertThat(accounts.findByEmail(email("s@example.org")).orElseThrow().state()).isEqualTo(AccountState.DISABLED);
    }

    @Test
    void aNewAccountIsActiveUnverifiedVersionZeroAndItsDeletionTimeIsFixedFromTheDatabaseClock() {
        long id = accounts.insertUnverified(email("New@Example.org"), "$argon2id$placeholder", Duration.ofDays(30)).orElseThrow();
        Account account = accounts.findById(id).orElseThrow();
        assertThat(account.emailNormalized()).isEqualTo("new@example.org");
        assertThat(account.emailDelivery()).isEqualTo("New@example.org");
        assertThat(account.state()).isEqualTo(AccountState.ACTIVE);
        assertThat(account.emailVerified()).isFalse();
        assertThat(account.policyAcceptancePending()).isFalse();
        assertThat(account.credentialsVersion()).isZero();
        assertThat(account.expiryWarnedAt()).isNull();
        assertThat(account.passwordHash()).isEqualTo("$argon2id$placeholder");
        assertThat(account.unverifiedDeleteAt()).isEqualTo(account.createdAt().plus(Duration.ofDays(30)));
        assertThat(account.toString()).doesNotContainIgnoringCase("new@example.org").doesNotContain("argon2id");
    }

    @Test
    void theRepositoryRefusesAnAddressThatWasNotNormalizedWithoutEchoingIt() {
        assertThatThrownBy(() -> accounts.insertUnverified(new AccountEmail("Mixed@Example.org", "Mixed@Example.org"), null,
                Duration.ofDays(30))).isInstanceOf(IllegalArgumentException.class)
                .message().doesNotContainIgnoringCase("mixed@example.org");
        assertThatThrownBy(() -> accounts.insertUnverified(null, null, Duration.ofDays(30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> accounts.insertUnverified(email("x@example.org"), null, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(count("account")).isZero();
    }

    // ----- columns -----

    @Test
    void theTablesHoldExactlyTheDesignedColumnsAndNoRoleOrProfileData() {
        assertThat(columns("account")).containsExactlyInAnyOrder("id", "email_normalized", "email_delivery", "password_hash", "state",
                "email_verified_at", "unverified_delete_at", "expiry_warned_at", "policy_acceptance_pending",
                "credentials_version", "created_at", "updated_at");
        assertThat(columns("policy_record")).containsExactlyInAnyOrder("account_id", "kind", "version", "recorded_at");
        assertThat(columns("security_event")).containsExactlyInAnyOrder("id", "occurred_at", "event_type", "account_id", "network_key");
    }

    private List<String> columns(String table) {
        return jdbc.sql("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = :t")
                .param("t", table).query(String.class).list();
    }

    // ----- policy records -----

    @Test
    void policyRecordsAreSeparatePerKindAndVersionAndRecordedOnce() {
        long id = insert("p@example.org").orElseThrow();
        for (PolicyKind kind : PolicyKind.values()) {
            assertThat(policies.record(id, kind, "v1")).isTrue();
        }
        assertThat(policies.record(id, PolicyKind.TERMS_ACCEPTED, "v1")).as("same kind and version twice").isFalse();
        assertThat(policies.record(id, PolicyKind.TERMS_ACCEPTED, "v2")).as("a new version is a new record").isTrue();
        assertThat(policies.findByAccount(id)).extracting(PolicyRecord::kind, PolicyRecord::version).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(PolicyKind.TERMS_ACCEPTED, "v1"),
                org.assertj.core.groups.Tuple.tuple(PolicyKind.TERMS_ACCEPTED, "v2"),
                org.assertj.core.groups.Tuple.tuple(PolicyKind.PRIVACY_NOTICE_ACKNOWLEDGED, "v1"),
                org.assertj.core.groups.Tuple.tuple(PolicyKind.AGE_ELIGIBILITY_CONFIRMED, "v1"));

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO policy_record (account_id, kind, version) VALUES (:a, 'MARKETING', 'v1')")
                .param("a", id).update()).as("unknown kind").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> policies.record(id, PolicyKind.TERMS_ACCEPTED, "v 1; drop"))
                .as("malformed version").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> policies.record(999_999_999L, PolicyKind.TERMS_ACCEPTED, "v1"))
                .as("no account").isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theDefaultPolicyVersionsArePlaceholderDrafts() {
        for (PolicyKind kind : PolicyKind.values()) {
            IdentityProperties.Document document = identity.policies().document(kind);
            assertThat(document.version()).isEqualTo(IdentityProperties.Document.PLACEHOLDER);
            assertThat(document.draft()).isTrue();
        }
    }

    // ----- deletion -----

    @Test
    void deletingAnAccountRemovesItsPolicyRecordsAndKeepsItsEventsWithoutTheLink() {
        Account gone = testAccounts.verified(TestAccounts.uniqueEmail());
        Account kept = testAccounts.verified(TestAccounts.uniqueEmail());
        for (long id : new long[] {gone.id(), kept.id()}) {
            jdbc.sql("INSERT INTO security_event (event_type, account_id) VALUES ('SIGN_UP', :a), ('LOGIN_SUCCEEDED', :a)")
                    .param("a", id).update();
        }

        jdbc.sql("DELETE FROM account WHERE id = :id").param("id", gone.id()).update();

        assertThat(policies.findByAccount(gone.id())).isEmpty();
        assertThat(policies.findByAccount(kept.id())).hasSize(3);
        assertThat(count("security_event")).as("events survive the account").isEqualTo(4);
        assertThat(jdbc.sql("SELECT count(*) FROM security_event WHERE account_id IS NULL").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM security_event WHERE account_id = :a").param("a", kept.id())
                .query(Long.class).single()).isEqualTo(2);
        assertThat(insert(gone.emailNormalized())).as("the address is free again").isPresent();
    }

    // ----- transaction boundaries -----

    @Test
    void anAccountAndItsPolicyRecordsCommitOrRollBackTogether() {
        transactions.executeWithoutResult(tx -> {
            long id = insert("rollback@example.org").orElseThrow();
            policies.record(id, PolicyKind.TERMS_ACCEPTED, "v1");
            tx.setRollbackOnly();
        });
        assertThat(count("account")).isZero();
        assertThat(count("policy_record")).isZero();

        long id = transactions.execute(tx -> {
            long created = insert("commit@example.org").orElseThrow();
            policies.record(created, PolicyKind.TERMS_ACCEPTED, "v1");
            return created;
        });
        assertThat(accounts.findById(id)).isPresent();
        assertThat(policies.findByAccount(id)).hasSize(1);
    }

    // ----- current account and the helper -----

    @Test
    void theHelperCreatesEachStateAndCurrentAccountReflectsIt() {
        Account unverified = testAccounts.unverified(TestAccounts.uniqueEmail());
        Account verified = testAccounts.verified(TestAccounts.uniqueEmail());
        Account pending = testAccounts.policyPending(TestAccounts.uniqueEmail());
        Account disabled = testAccounts.disabled(TestAccounts.uniqueEmail());

        CurrentAccount u = CurrentAccount.of(unverified);
        assertThat(u.emailVerified()).isFalse();
        assertThat(u.unverifiedDeletionTime()).isEqualTo(unverified.unverifiedDeleteAt()).isNotNull();
        assertThat(u.unrestricted()).isFalse();
        assertThat(policies.findByAccount(unverified.id())).hasSize(3);

        CurrentAccount v = CurrentAccount.of(verified);
        assertThat(v.emailVerified()).isTrue();
        assertThat(v.unverifiedDeletionTime()).isNull();
        assertThat(v.unrestricted()).isTrue();
        assertThat(v.state()).isEqualTo(AccountState.ACTIVE);

        CurrentAccount p = CurrentAccount.of(pending);
        assertThat(p.emailVerified()).isTrue();
        assertThat(p.policyAcceptancePending()).isTrue();
        assertThat(p.unrestricted()).isFalse();
        assertThat(policies.findByAccount(pending.id())).isEmpty();

        CurrentAccount d = CurrentAccount.of(disabled);
        assertThat(d.state()).isEqualTo(AccountState.DISABLED);
        assertThat(d.unrestricted()).isFalse();
    }
}
