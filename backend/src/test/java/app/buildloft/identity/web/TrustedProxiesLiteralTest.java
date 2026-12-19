package app.buildloft.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The syntax-only IP literal check used for forwarded client addresses and proxy settings (DEC-027). */
class TrustedProxiesLiteralTest {

    @Test
    void ipv4AndIpv6LiteralsAreAccepted() {
        for (String valid : new String[] {"203.0.113.7", "0.0.0.0", "255.255.255.255", "10.0.0.1", "2001:db8::7",
                "::1", "::", "1::", "fe80::1", "2001:0DB8:0000:0000:0000:0000:0000:0007", "1:2:3:4:5:6:7:8",
                "1:2:3:4:5:6:7::", "::2:3:4:5:6:7:8", "::ffff:192.0.2.1", "::192.0.2.1", "64:ff9b::198.51.100.4",
                "1:2:3:4:5:6:192.0.2.1"}) {
            assertThat(TrustedProxies.isIpLiteral(valid)).as(valid).isTrue();
            assertThat(TrustedProxies.literal(valid)).as(valid).isNotNull();
        }
    }

    @Test
    void anythingElseIsRefusedWithoutResolvingIt() {
        // "localhost" and "caddy" would resolve through DNS or the hosts file if they were looked up; they are refused.
        for (String invalid : new String[] {null, "", " ", "unknown", "localhost", "caddy", "client.example",
                "203.0.113.7:5678", "[2001:db8::7]", "[2001:db8::7]:443", "203.0.113.7 ", " 203.0.113.7",
                "203.0.113.7,198.51.100.1", "256.1.1.1", "1.2.3", "1.2.3.4.5", "127.1", "01.2.3.4", "1.2.3.04",
                "0x7f.0.0.1", "fe80::1%eth0", "fe80::1%1", ":", ":::", "1:::2", "1::2::3", ":1:2:3:4:5:6:7",
                "1:2:3:4:5:6:7:", "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7:8::", "12345::1", "g::1", "::ffff:256.0.0.1",
                "1:2:3:4:5:6:7:1.2.3.4", "1.2.3.4::", "::1.2.3", "<script>", "%00", "1".repeat(46),
                "a".repeat(5000)}) {
            assertThat(TrustedProxies.isIpLiteral(invalid)).as(String.valueOf(invalid)).isFalse();
            assertThat(TrustedProxies.literal(invalid)).as(String.valueOf(invalid)).isNull();
        }
    }

    @Test
    void randomIpv6AddressesInFullAndCompressedFormParseToTheSameAddress() throws Exception {
        Random random = new Random(20261219);
        for (int i = 0; i < 2000; i++) {
            byte[] bytes = new byte[16];
            random.nextBytes(bytes);
            // runs of zero groups, so that compression is exercised
            int start = random.nextInt(8);
            int length = random.nextInt(9 - start);
            for (int g = start; g < start + length; g++) {
                bytes[2 * g] = 0;
                bytes[2 * g + 1] = 0;
            }
            InetAddress address = Inet6Address.getByAddress(null, bytes, -1);
            String full = address.getHostAddress();
            String compressed = full.replaceFirst("(^|:)0(:0)+(:|$)", "::");
            for (String text : new String[] {full, compressed, full.toUpperCase()}) {
                assertThat(TrustedProxies.isIpLiteral(text)).as(text).isTrue();
                assertThat(TrustedProxies.literal(text)).as(text).isEqualTo(InetAddress.getByAddress(bytes));
            }
        }
    }
}
