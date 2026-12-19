package app.buildloft.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.BuildloftBackendApplication;
import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.support.PostgresTestConfig;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Forwarded headers from a peer that is not a configured proxy are ignored, and a misconfigured proxy setting stops
 * the real application before its web server accepts a request (FR-ID-076, FR-ID-077). Real embedded server only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "buildloft.jobs.enabled=false",
        // A proxy address that is not this test's own address: the test client is an untrusted peer.
        "buildloft.identity.network.trusted-proxies=192.0.2.10"
})
@Import({PostgresTestConfig.class, UntrustedProxyTest.Echo.class})
class UntrustedProxyTest {

    @Autowired WebServerApplicationContext context;

    @RestController
    static class Echo {
        @GetMapping("/api/test/untrusted-client")
        String client(HttpServletRequest request) {
            return request.getRemoteAddr() + "|" + request.isSecure();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EchoRules {
        @Bean
        EndpointRules untrustedProxyEchoRules() {
            return () -> List.of(EndpointRule.publicEndpoint(HttpMethod.GET, "/api/test/untrusted-client"));
        }
    }

    @Test
    void aSpoofedForwardedHeaderFromAnUntrustedClientIsIgnored() {
        RealServerClient http = new RealServerClient("127.0.0.1", context.getWebServer().getPort());

        assertThat(http.get("/api/test/untrusted-client", "X-Forwarded-For", "203.0.113.7", "X-Forwarded-Proto", "https").body())
                .isEqualTo("127.0.0.1|false");
        assertThat(http.get("/api/test/untrusted-client", "X-Forwarded-For", "192.0.2.10, 203.0.113.7").body())
                .isEqualTo("127.0.0.1|false");
    }

    @Test
    void malformedOrEmptyForwardedValuesFromAnUntrustedClientAreIgnoredNotRefused() {
        // DEC-027: the refusal is only for trusted proxies; a direct client keeps its socket address whatever it sends.
        int port = context.getWebServer().getPort();
        List<String> values = new java.util.ArrayList<>(ForwardedAddressTest.MALFORMED);
        values.addAll(ForwardedAddressTest.EMPTY);
        values.addAll(List.of("203.0.113.7", "2001:db8::7", "10.0.0.1, 192.0.2.10, 203.0.113.9"));
        for (String value : values) {
            RealServerClient.RawResponse v4 = RealServerClient.raw("127.0.0.1", port, "/api/test/untrusted-client",
                    "X-Forwarded-For: " + value);
            assertThat(v4.status()).as(value).isEqualTo(200);
            assertThat(v4.body()).as(value).isEqualTo("127.0.0.1|false");
            RealServerClient.RawResponse v6 = RealServerClient.raw("::1", port, "/api/test/untrusted-client",
                    "X-Forwarded-For: " + value);
            assertThat(v6.status()).as(value).isEqualTo(200);
            assertThat(v6.body()).as(value).isEqualTo("0:0:0:0:0:0:0:1|false");
        }
        RealServerClient.RawResponse twice = RealServerClient.raw("127.0.0.1", port, "/api/test/untrusted-client",
                "X-Forwarded-For: 203.0.113.7", "X-Forwarded-For: unknown");
        assertThat(twice.body()).isEqualTo("127.0.0.1|false");
    }

    @Test
    void aSpoofedForwardedHeaderOverIpv6IsIgnored() {
        RealServerClient http = new RealServerClient("[::1]", context.getWebServer().getPort());

        assertThat(http.get("/api/test/untrusted-client", "X-Forwarded-For", "2001:db8::9").body())
                .isEqualTo("0:0:0:0:0:0:0:1|false");
    }

    @Test
    void theRealApplicationRefusesToStartWithAMisconfiguredProxySetting() {
        String[][] cases = {
                {"buildloft.identity.network.trusted-proxies=0.0.0.0", "unspecified address"},
                {"buildloft.identity.network.trusted-proxies=::", "unspecified address"},
                {"buildloft.identity.network.trusted-proxies=caddy", "not an IPv4 or IPv6 address literal"},
                {"buildloft.identity.network.trusted-proxies=10.0.0.0/8", "not an IPv4 or IPv6 address literal"},
                {"server.forward-headers-strategy=native", "server.forward-headers-strategy must be none"},
                {"server.tomcat.remoteip.internal-proxies=.*", "server.tomcat.remoteip.internal-proxies must not be set"},
        };
        for (String[] c : cases) {
            assertThatThrownBy(() -> start(c[0]).close()).as(c[0]).rootCause().hasMessageContaining(c[1]);
        }
    }

    @Test
    void theRealApplicationRefusesReducedHashingParametersInTheDefaultProfileAndInStaging() {
        // The same start as spring-boot:run (default profile local, LOCAL environment), then staging (DEC-027).
        String floor = "below the approved Argon2id floor, which every environment enforces";
        assertThatThrownBy(() -> start("buildloft.identity.hash.memory-kib=16384").close())
                .rootCause().hasMessageContaining(floor);
        assertThatThrownBy(() -> start("buildloft.identity.hash.iterations=1", "buildloft.environment=STAGING").close())
                .rootCause().hasMessageContaining(floor);
    }

    @Test
    void theRealApplicationRefusesToStartInProductionWithoutATrustedProxy() {
        assertThatThrownBy(() -> start("buildloft.environment=PRODUCTION",
                "buildloft.public-base-url=https://app.example.org").close())
                .rootCause().hasMessageContaining("trusted-proxies is required in production");
    }

    /** Starts the real application with an embedded server on a free port. It fails before any database access. */
    private static org.springframework.context.ConfigurableApplicationContext start(String... properties) {
        String[] all = new String[properties.length + 2];
        all[0] = "server.port=0";
        all[1] = "buildloft.jobs.enabled=false";
        System.arraycopy(properties, 0, all, 2, properties.length);
        // Command-line arguments, because builder properties are defaults that application.yml would override.
        return new SpringApplicationBuilder(BuildloftBackendApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(java.util.Arrays.stream(all).map(p -> "--" + p).toArray(String[]::new));
    }
}
