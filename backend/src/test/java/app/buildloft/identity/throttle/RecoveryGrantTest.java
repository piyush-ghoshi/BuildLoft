package app.buildloft.identity.throttle;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.account.Account;
import app.buildloft.identity.support.TestAccounts;
import app.buildloft.support.LogCapture;
import app.buildloft.support.PostgresTestConfig;
import jakarta.servlet.http.Cookie;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Recovery grants on a real PostgreSQL (FR-ID-175, founder Part 6): random 32-byte values stored only as SHA-256, bound
 * to the account and its credentials version, 15 minutes, one successful use decided atomically, burned after 3
 * failures, invalidated by a credential change, and the cookie that carries them. How a grant passes protected mode is
 * in {@code ThrottleServiceTest}; that it grants nothing else over HTTP is in {@code ThrottleHttpTest}.
 */
@SpringBootTest(properties = {"buildloft.jobs.enabled=false", "spring.datasource.hikari.maximum-pool-size=30"})
@Import(PostgresTestConfig.class)
class RecoveryGrantTest {

    @Autowired RecoveryGrants grants;
    @Autowired IdentityProperties identity;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired ApplicationContext context;

    TestAccounts accounts;
    Account account;

    @BeforeEach
    void clean() {
        accounts = TestAccounts.from(context);
        accounts.deleteAll();
        account = accounts.verified(TestAccounts.uniqueEmail());
    }

    private String issue(Account a) {
        return transactions.execute(tx -> grants.issue(a.id(), a.credentialsVersion()));
    }

    private static byte[] sha256(byte[] value) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(value);
    }

    @Test
    void aGrantIsThirtyTwoRandomBytesStoredOnlyAsItsHash() throws Exception {
        String value;
        try (LogCapture logs = LogCapture.of("")) {
            value = issue(account);
            assertThat(grants.isUsable(value, account.id())).isTrue();
            grants.recordFailure(value, account.id());
            assertThat(grants.consume(value, account.id())).isTrue();
            assertThat(logs.text()).doesNotContain(value);
        }
        byte[] raw = Base64.getUrlDecoder().decode(value);
        assertThat(value).hasSize(43).matches("[A-Za-z0-9_-]{43}");
        assertThat(raw).hasSize(32);
        assertThat(issue(account)).isNotEqualTo(value);

        List<String> rows = jdbc.sql("SELECT row_to_json(g)::text FROM recovery_grant g").query(String.class).list();
        assertThat(rows).hasSize(2);
        String hex = HexFormat.of().formatHex(raw);
        for (String row : rows) {
            assertThat(row).doesNotContain(value).doesNotContain(hex)
                    .doesNotContain(Base64.getEncoder().encodeToString(raw).replace("=", ""));
        }
        byte[] stored = jdbc.sql("SELECT grant_hash FROM recovery_grant WHERE used_at IS NOT NULL").query(byte[].class).single();
        assertThat(stored).isEqualTo(sha256(raw));
        assertThat(jdbc.sql("SELECT credentials_version FROM recovery_grant WHERE used_at IS NOT NULL").query(Long.class).single())
                .isEqualTo(account.credentialsVersion());
        assertThat(jdbc.sql("SELECT extract(epoch FROM expires_at - created_at)::int FROM recovery_grant WHERE used_at IS NOT NULL")
                .query(Integer.class).single()).isEqualTo(15 * 60);
    }

    @Test
    void ofTwentyConcurrentUsesExactlyOneSucceeds() throws Exception {
        for (int round = 0; round < 5; round++) {
            String value = issue(account);
            int threads = 20;
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Callable<Boolean>> calls = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    calls.add(() -> {
                        start.await();
                        return transactions.execute(tx -> grants.consume(value, account.id()));
                    });
                }
                List<Future<Boolean>> futures = new ArrayList<>();
                for (Callable<Boolean> c : calls) {
                    futures.add(pool.submit(c));
                }
                start.countDown();
                int successes = 0;
                for (Future<Boolean> f : futures) {
                    if (Boolean.TRUE.equals(f.get())) {
                        successes++;
                    }
                }
                assertThat(successes).as("round " + round).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
            assertThat(grants.consume(value, account.id())).as("used").isFalse();
            assertThat(grants.isUsable(value, account.id())).isFalse();
        }
    }

    @Test
    void anExpiredGrantDoesNotWork() {
        String value = issue(account);
        jdbc.sql("UPDATE recovery_grant SET created_at = now() - interval '16 minutes', expires_at = now() - interval '1 minute'")
                .update();
        assertThat(grants.isUsable(value, account.id())).isFalse();
        assertThat(grants.consume(value, account.id())).isFalse();
    }

    @Test
    void aGrantIsBoundToItsAccountAndToTheCredentialsVersionOfTheReset() {
        String value = issue(account);
        Account other = accounts.verified(TestAccounts.uniqueEmail());
        assertThat(grants.isUsable(value, other.id())).isFalse();
        assertThat(grants.consume(value, other.id())).isFalse();

        // A later credential change raises the version: the grant from before it no longer works.
        jdbc.sql("UPDATE account SET credentials_version = credentials_version + 1 WHERE id = :id").param("id", account.id()).update();
        assertThat(grants.isUsable(value, account.id())).isFalse();
        assertThat(grants.consume(value, account.id())).isFalse();

        // A grant issued at the new version works.
        Account changed = context.getBean(app.buildloft.identity.account.AccountRepository.class).findById(account.id()).orElseThrow();
        String fresh = issue(changed);
        assertThat(grants.consume(fresh, account.id())).isTrue();
    }

    @Test
    void invalidationRemovesEveryGrantOfTheAccount() {
        String a = issue(account);
        String b = issue(account);
        Account other = accounts.verified(TestAccounts.uniqueEmail());
        String c = issue(other);
        assertThat(grants.invalidateAll(account.id())).isEqualTo(2);
        assertThat(grants.isUsable(a, account.id())).isFalse();
        assertThat(grants.isUsable(b, account.id())).isFalse();
        assertThat(grants.isUsable(c, other.id())).isTrue();
        // Deleting the account removes its grants (cascade).
        jdbc.sql("DELETE FROM account WHERE id = :id").param("id", other.id()).update();
        assertThat(jdbc.sql("SELECT count(*) FROM recovery_grant").query(Long.class).single()).isZero();
    }

    @Test
    void theThirdFailureBurnsTheGrant() {
        String value = issue(account);
        assertThat(grants.recordFailure(value, account.id())).isFalse();
        assertThat(grants.recordFailure(value, account.id())).isFalse();
        assertThat(grants.isUsable(value, account.id())).isTrue();
        assertThat(grants.recordFailure(value, account.id())).as("third failure").isTrue();
        assertThat(grants.isUsable(value, account.id())).isFalse();
        assertThat(grants.consume(value, account.id())).isFalse();
        assertThat(grants.recordFailure(value, account.id())).as("already burned").isFalse();
        assertThat(jdbc.sql("SELECT failures FROM recovery_grant").query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    void malformedOrUnknownValuesNeverWork() {
        issue(account);
        byte[] random = new byte[32];
        new java.security.SecureRandom().nextBytes(random);
        String unknown = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        for (String bad : new String[] {null, "", "short", unknown, unknown.substring(1) + "!", unknown + "A"}) {
            assertThat(grants.isUsable(bad, account.id())).as(String.valueOf(bad)).isFalse();
            assertThat(grants.consume(bad, account.id())).isFalse();
            assertThat(grants.recordFailure(bad, account.id())).isFalse();
        }
    }

    // ----- cookie -----

    /** As production configures it: Secure cookies (the test context runs the local profile, which turns Secure off). */
    private RecoveryGrants secureGrants() {
        return new RecoveryGrants(jdbc, identity.recovery(), new IdentityProperties.Cookie(true));
    }

    @Test
    void theCookieIsHostPrefixedHttpOnlySecureStrictWithTheGrantLifetime() {
        RecoveryGrants grants = secureGrants();
        ResponseCookie cookie = grants.cookie("value-placeholder");
        assertThat(cookie.getName()).isEqualTo("__Host-recovery");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofMinutes(15));
        // The Set-Cookie header as sent.
        assertThat(cookie.toString()).startsWith("__Host-recovery=value-placeholder; Path=/; Max-Age=900; ")
                .contains("; Secure; HttpOnly; SameSite=Strict").doesNotContainIgnoringCase("domain=");

        ResponseCookie clearing = grants.clearingCookie();
        assertThat(clearing.getName()).isEqualTo("__Host-recovery");
        assertThat(clearing.getValue()).isEmpty();
        assertThat(clearing.getMaxAge()).isZero();
        assertThat(clearing.isHttpOnly()).isTrue();
        assertThat(clearing.isSecure()).isTrue();
        assertThat(clearing.getSameSite()).isEqualTo("Strict");
        assertThat(clearing.getPath()).isEqualTo("/");
    }

    @Test
    void onPlainLocalHttpTheCookieHasNoPrefixAndNoSecureFlag() {
        assertThat(identity.cookie().secure()).as("the local profile of the test context").isFalse();
        ResponseCookie cookie = grants.cookie("v");
        assertThat(cookie.getName()).isEqualTo("recovery");
        assertThat(cookie.isSecure()).isFalse();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
    }

    @Test
    void onlyAWellFormedValueUnderTheGrantCookieNameIsRead() {
        String value = issue(account);
        RecoveryGrants grants = secureGrants();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("recovery", value), new Cookie("XSRF-TOKEN", "x"));
        assertThat(grants.read(request)).as("the unprefixed name is not the production cookie").isEmpty();
        request.setCookies(new Cookie("__Host-recovery", "not-a-grant"));
        assertThat(grants.read(request)).isEmpty();
        request.setCookies(new Cookie("__Host-recovery", value));
        assertThat(grants.read(request)).contains(value);
        assertThat(grants.read(new MockHttpServletRequest())).isEmpty();
        assertThat(grants.cookieName().toLowerCase(Locale.ROOT)).contains("recovery");
    }
}
