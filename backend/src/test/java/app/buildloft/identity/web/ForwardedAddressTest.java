package app.buildloft.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.common.error.ApiError;
import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.identity.web.RealServerClient.RawResponse;
import app.buildloft.support.PostgresTestConfig;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Malformed forwarded client addresses from a trusted proxy (DEC-027, FR-ID-076), on the real embedded server over raw
 * sockets. The test client connects from 127.0.0.1 or ::1, both configured as trusted proxies here. The untrusted
 * side of the same cases is in {@code UntrustedProxyTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.identity.network.trusted-proxies=127.0.0.1,::1"
})
@Import({PostgresTestConfig.class, ForwardedAddressTest.Probe.class})
class ForwardedAddressTest {

    /** X-Forwarded-For values that must never become a client identity. */
    static final List<String> MALFORMED = List.of("unknown", "client.example", "localhost", "caddy",
            "203.0.113.7:5678", "[2001:db8::7]", "[2001:db8::7]:443", "garbage<>\"';", "999.1.1.1", "1.2.3.4.5",
            "fe80::1%eth0", "0x7f000001", "9".repeat(3000), "203.0.113.7, unknown", "198.51.100.1, 203.0.113.7:80");

    /** X-Forwarded-For values that hold no address at all. */
    static final List<String> EMPTY = List.of("", "   ", ",", " , ,");

    @Autowired WebServerApplicationContext context;
    @Autowired JsonMapper json;

    @RestController
    static class Probe {
        static final AtomicInteger calls = new AtomicInteger();

        @GetMapping("/api/test/forwarded-client")
        String client(HttpServletRequest request) {
            calls.incrementAndGet();
            return request.getRemoteAddr();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeRules {
        @Bean
        EndpointRules forwardedAddressProbeRules() {
            return () -> List.of(EndpointRule.publicEndpoint(HttpMethod.GET, "/api/test/forwarded-client"));
        }
    }

    @Test
    void validForwardedAddressesBecomeTheClientAddress() {
        assertThat(ok("127.0.0.1", "X-Forwarded-For: 203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(ok("127.0.0.1", "X-Forwarded-For: 2001:db8::7")).isEqualTo("2001:db8::7");
        assertThat(ok("127.0.0.1", "X-Forwarded-For: ::ffff:192.0.2.1")).isEqualTo("::ffff:192.0.2.1");
        assertThat(ok("::1", "X-Forwarded-For: 198.51.100.4")).isEqualTo("198.51.100.4");
        assertThat(ok("::1", "X-Forwarded-For: 2001:db8::9")).isEqualTo("2001:db8::9");
    }

    @Test
    void onlyTheHopAddedByTheTrustedProxyCountsInAChain() {
        // Whatever stands left of the proxy's entry came from the client and is never used, even when malformed.
        assertThat(ok("127.0.0.1", "X-Forwarded-For: unknown, 10.0.0.1, 192.0.2.44, 203.0.113.9")).isEqualTo("203.0.113.9");
        assertThat(ok("127.0.0.1", "X-Forwarded-For: [::1]:80, client.example, 203.0.113.9")).isEqualTo("203.0.113.9");
        // entries of the configured proxy itself are skipped
        assertThat(ok("127.0.0.1", "X-Forwarded-For: 203.0.113.9, 127.0.0.1")).isEqualTo("203.0.113.9");
    }

    @Test
    void aMalformedForwardedAddressFromATrustedProxyIsRefusedAndNeverReachesTheApplication() {
        for (String socket : new String[] {"127.0.0.1", "::1"}) {
            for (String value : MALFORMED) {
                refused(socket, "X-Forwarded-For: " + value);
            }
        }
        // the same header twice: Tomcat joins them, and the right-most value is malformed
        refused("127.0.0.1", "X-Forwarded-For: 203.0.113.7", "X-Forwarded-For: unknown");
    }

    @Test
    void aForwardedHeaderWithoutAnyAddressIsRefused() {
        for (String value : EMPTY) {
            refused("127.0.0.1", "X-Forwarded-For: " + value);
        }
        refused("127.0.0.1", "X-Forwarded-For:");
    }

    @Test
    void withoutAForwardedHeaderTheProxyAddressIsKeptAsBefore() {
        // Unchanged behavior (Caddy always sends the header); recorded as an open decision in the security doc.
        assertThat(ok("127.0.0.1")).isEqualTo("127.0.0.1");
    }

    private String ok(String socket, String... headerLines) {
        RawResponse response = RealServerClient.raw(socket, context.getWebServer().getPort(), "/api/test/forwarded-client",
                headerLines);
        assertThat(response.status()).as(String.join(" | ", headerLines)).isEqualTo(200);
        return response.body();
    }

    private void refused(String socket, String... headerLines) {
        String label = socket + " " + abbreviate(String.join(" | ", headerLines));
        int before = Probe.calls.get();
        RawResponse response = RealServerClient.raw(socket, context.getWebServer().getPort(), "/api/test/forwarded-client",
                headerLines);
        assertThat(response.status()).as(label).isEqualTo(400);
        ApiError error = json.readValue(response.body(), ApiError.class);
        assertThat(error.code()).as(label).isEqualTo("BAD_REQUEST");
        assertThat(error.status()).as(label).isEqualTo(400);
        assertThat(error.path()).as(label).isEqualTo("/api/test/forwarded-client");
        String head = response.head().toLowerCase(Locale.ROOT);
        assertThat(head).as(label).contains("content-type: application/json").contains("content-security-policy:")
                .contains("cache-control: no-cache, no-store");
        // the refused value is not echoed back
        for (String line : headerLines) {
            String value = line.substring(line.indexOf(':') + 1).strip();
            if (value.length() > 3) {
                assertThat(response.body()).as(label).doesNotContain(value);
            }
        }
        assertThat(Probe.calls.get()).as(label + ": the endpoint ran").isEqualTo(before);
    }

    private static String abbreviate(String text) {
        return text.length() > 80 ? text.substring(0, 80) + "..." : text;
    }
}
