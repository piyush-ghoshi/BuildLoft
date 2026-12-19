package app.buildloft.identity.throttle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.identity.account.AccountEmail;
import app.buildloft.support.LogCapture;
import ch.qos.logback.classic.Level;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Network and account keys (FR-ID-073, FR-ID-076): IPv4 whole, IPv6 by /64, IPv4-mapped as IPv4, keyed by the server
 * secret with a separate prefix per kind. The real-server address handling (trusted proxy, spoofed header) is tested in
 * {@code ForwardedAddressTest} and {@code UntrustedProxyTest}; the key is taken from the address those tests verify.
 */
class NetworkKeyResolverTest {

    private static final String SECRET = "network-key-test-secret-0123456789abcdef";
    private final NetworkKeyResolver keys = new NetworkKeyResolver(SECRET);

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void ipv4AddressesAreKeyedWholeAndDiffer() {
        byte[] a = keys.networkKey("203.0.113.7");
        assertThat(a).hasSize(32);
        assertThat(keys.networkKey("203.0.113.7")).isEqualTo(a);
        assertThat(keys.networkKey("203.0.113.8")).isNotEqualTo(a);
        assertThat(keys.networkKey("198.51.100.7")).isNotEqualTo(a);
    }

    @Test
    void ipv6AddressesInOneSlash64ShareAKeyAndOtherSlash64sDiffer() {
        byte[] a = keys.networkKey("2001:db8:aaaa:bbbb::1");
        assertThat(keys.networkKey("2001:db8:aaaa:bbbb:ffff:ffff:ffff:ffff")).isEqualTo(a);
        assertThat(keys.networkKey("2001:0db8:aaaa:bbbb:0:0:0:abcd")).as("another text form, same /64").isEqualTo(a);
        assertThat(keys.networkKey("2001:db8:aaaa:bbbc::1")).as("the neighbouring /64").isNotEqualTo(a);
        assertThat(keys.networkKey("2001:db9:aaaa:bbbb::1")).isNotEqualTo(a);
    }

    @Test
    void anIpv4MappedIpv6AddressIsTheIpv4Address() {
        assertThat(keys.networkKey("::ffff:203.0.113.7")).isEqualTo(keys.networkKey("203.0.113.7"));
        assertThat(keys.networkKey("::ffff:cb00:7107")).isEqualTo(keys.networkKey("203.0.113.7"));
        // A plain IPv6 address that only shares the low bits is not mapped.
        assertThat(keys.networkKey("::cb00:7107")).isNotEqualTo(keys.networkKey("203.0.113.7"));
    }

    @Test
    void aZoneOnASocketAddressIsDroppedAndNonLiteralsAreRefusedWithoutEchoingThem() {
        assertThat(keys.networkKey("fe80::1%eth0")).isEqualTo(keys.networkKey("fe80::1"));
        for (String bad : new String[] {"unknown", "localhost", "example.org", "203.0.113.7:443", "", " 203.0.113.7", null}) {
            assertThatThrownBy(() -> keys.networkKey(bad)).as(String.valueOf(bad))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("the client address is not an IP literal");
        }
    }

    @Test
    void theKeyComesFromTheServletRequestClientAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.23");
        request.addHeader("X-Forwarded-For", "203.0.113.99");
        assertThat(keys.networkKey(request)).as("headers are not read here; the proxy rule already ran")
                .isEqualTo(keys.networkKey("198.51.100.23"));
    }

    @Test
    void theAccountKeyDependsOnlyOnTheNormalizedAddressSoKnownAndUnknownAddressesAreKeyedAlike() {
        String normalized = AccountEmail.normalize("Student.One@Example.ORG").orElseThrow();
        byte[] key = keys.accountKey(normalized);
        assertThat(key).hasSize(32);
        assertThat(keys.accountKey(AccountEmail.normalize("student.one@example.org").orElseThrow())).isEqualTo(key);
        assertThat(keys.accountKey("student.two@example.org")).isNotEqualTo(key);
        // The resolver has no database or account lookup: the same function serves every address.
        assertThat(NetworkKeyResolver.class.getDeclaredFields()).extracting(f -> f.getType().getSimpleName())
                .containsOnly("int", "Logger", "byte[]", "SecretKeySpec");
        assertThatThrownBy(() -> keys.accountKey(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keyKindsAreDomainSeparatedAndKeyedBySecret() {
        // The same bytes as an IPv4 address and as an IPv6 /64 prefix, and as an account string, give different keys.
        assertThat(keys.networkKey("1.2.3.4")).isNotEqualTo(keys.networkKey("102:304::"));
        assertThat(keys.accountKey("1.2.3.4")).isNotEqualTo(keys.networkKey("1.2.3.4"));
        NetworkKeyResolver other = new NetworkKeyResolver("another-network-key-secret-0123456789abc");
        assertThat(other.networkKey("203.0.113.7")).isNotEqualTo(keys.networkKey("203.0.113.7"));
        assertThat(other.accountKey("a@example.org")).isNotEqualTo(keys.accountKey("a@example.org"));
        // The key is not a plain hash of the address.
        assertThat(hex(keys.networkKey("203.0.113.7"))).doesNotContain("cb007107");
    }

    @Test
    void aMissingSecretIsReplacedByARandomOneWithAWarning() {
        try (LogCapture logs = LogCapture.of(NetworkKeyResolver.class.getName())) {
            NetworkKeyResolver first = new NetworkKeyResolver(null);
            NetworkKeyResolver second = new NetworkKeyResolver("");
            assertThat(first.networkKey("203.0.113.7")).isNotEqualTo(second.networkKey("203.0.113.7"));
            assertThat(logs.has(Level.WARN, "buildloft.identity.network.hash-secret is not set")).isTrue();
        }
        assertThat(keys.toString()).doesNotContain(SECRET);
    }
}
