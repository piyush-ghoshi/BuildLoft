package app.buildloft.identity.throttle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.identity.account.Account;
import app.buildloft.identity.support.TestAccounts;
import app.buildloft.support.PostgresTestConfig;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The HTTP side of throttling: a refusal is {@code 429 RATE_LIMITED} with {@code Retry-After} in the standard error
 * contract (FR-ID-072), keyed by the request's client address; and a recovery grant cookie gives no authority anywhere
 * (FR-ID-175: "the grant shall grant nothing else"). The probe endpoints exist only in this test; the real endpoints
 * that call the throttle arrive with subtasks 7 to 9.
 */
@SpringBootTest(properties = {"buildloft.jobs.enabled=false", "buildloft.identity.throttle.verify-per-network=2/1h"})
@AutoConfigureMockMvc
@Import({PostgresTestConfig.class, ThrottleHttpTest.Probe.class})
class ThrottleHttpTest {

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @Autowired RecoveryGrants grants;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcClient jdbc;

    @RestController
    static class Probe {
        private final ThrottleService throttle;
        private final NetworkKeyResolver keys;

        Probe(ThrottleService throttle, NetworkKeyResolver keys) {
            this.throttle = throttle;
            this.keys = keys;
        }

        @PostMapping("/api/test/throttle/verify")
        String verify(HttpServletRequest request) {
            throttle.admitVerification(keys.networkKey(request));
            return "admitted";
        }

        @GetMapping("/api/test/throttle/private")
        String privateRead() {
            return "private";
        }

        @PostMapping("/api/test/throttle/private")
        String privateWrite() {
            return "private";
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeRules {
        @Bean
        EndpointRules throttleProbeRules() {
            return () -> List.of(
                    EndpointRule.publicEndpoint(HttpMethod.POST, "/api/test/throttle/verify"),
                    new EndpointRule(null, "/api/test/throttle/private", EndpointRule.Access.AUTHENTICATED));
        }
    }

    @BeforeEach
    void clean() {
        TestAccounts.from(context).deleteAll();
    }

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    @Test
    void aRefusalIs429RateLimitedWithRetryAfterInTheErrorContract() throws Exception {
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("198.51.100.5"))).andExpect(status().isOk());
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("198.51.100.5"))).andExpect(status().isOk());
        MvcResult refused = mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("198.51.100.5")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.path").value("/api/test/throttle/verify"))
                .andExpect(header().exists("Retry-After"))
                .andReturn();
        long retryAfter = Long.parseLong(refused.getResponse().getHeader("Retry-After"));
        assertThat(retryAfter).isBetween(1L, 2 * 3600L);
        assertThat(refused.getResponse().getContentAsString()).doesNotContain("198.51.100.5").doesNotContain("verify-network");
        // Another client address has its own key; an IPv6 neighbour in another /64 too.
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("198.51.100.6"))).andExpect(status().isOk());
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("2001:db8:1:2::5"))).andExpect(status().isOk());
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("2001:db8:1:2::6"))).andExpect(status().isOk());
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("2001:db8:1:2:ffff::1")))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post("/api/test/throttle/verify").with(csrf()).with(from("2001:db8:1:3::1"))).andExpect(status().isOk());
        // No raw address is stored.
        assertThat(jdbc.sql("SELECT string_agg(encode(key, 'escape'), ',') FROM auth_throttle").query(String.class).single())
                .doesNotContain("198.51.100").doesNotContain("2001:db8");
    }

    @Test
    void aRecoveryGrantCookieAuthorizesNothing() throws Exception {
        Account account = TestAccounts.from(context).verified(TestAccounts.uniqueEmail());
        String value = transactions.execute(tx -> grants.issue(account.id(), account.credentialsVersion()));
        Cookie grant = new Cookie(grants.cookieName(), value);

        MvcResult read = mvc.perform(get("/api/test/throttle/private").cookie(grant))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_REQUIRED")).andReturn();
        mvc.perform(post("/api/test/throttle/private").with(csrf()).cookie(grant))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
        mvc.perform(post("/api/test/throttle/verify").cookie(grant))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        assertThat(read.getRequest().getSession(false)).as("no session is created from a grant").isNull();
        // Nothing consumed or counted the grant.
        assertThat(grants.isUsable(value, account.id())).isTrue();
        assertThat(jdbc.sql("SELECT failures FROM recovery_grant").query(Integer.class).single()).isZero();
    }
}
