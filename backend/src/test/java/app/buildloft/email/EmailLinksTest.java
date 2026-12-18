package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** FR-CONF-002: links come from configuration and cannot be steered by caller input. */
class EmailLinksTest {

    private final EmailLinks links = new EmailLinks("https://app.example.test/");

    @Test
    void buildsLinksFromTheConfiguredBaseWithoutADoubleSlash() {
        assertThat(links.link(Map.of("token", "abc123"), "verify", "email"))
                .isEqualTo("https://app.example.test/verify/email?token=abc123");
        assertThat(links.link(null, "reset")).isEqualTo("https://app.example.test/reset");
    }

    @Test
    void percentEncodesPathSegmentsAndQueryValues() {
        assertThat(links.link(Map.of("t", "a b&c=d/é"), "x y"))
                .isEqualTo("https://app.example.test/x%20y?t=a%20b%26c%3Dd%2F%C3%A9");
    }

    @Test
    void queryParametersAreOrderedSoLinksAreStable() {
        assertThat(links.link(Map.of("b", "2", "a", "1"), "p")).isEqualTo("https://app.example.test/p?a=1&b=2");
    }

    @Test
    void refusesPathSegmentsThatCouldChangeTheTarget() {
        for (String bad : new String[] {"..", ".", "", "a/b", "a\\b", null}) {
            assertThatThrownBy(() -> links.link(null, bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void refusesAnUnsafeBaseUrl() {
        for (String bad : new String[] {"ftp://example.test", "javascript:alert(1)", "/relative", "https://user:pw@example.test",
                "https://example.test/?q=1", "https://example.test/#frag"}) {
            assertThatThrownBy(() -> new EmailLinks(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aBaseWithAPathPrefixIsKept() {
        assertThat(new EmailLinks("http://localhost:5173/app").link(Map.of("t", "1"), "verify"))
                .isEqualTo("http://localhost:5173/app/verify?t=1");
    }
}