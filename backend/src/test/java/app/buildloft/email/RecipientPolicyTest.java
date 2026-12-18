package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.config.BuildloftProperties.Environment;
import java.util.List;
import org.junit.jupiter.api.Test;

/** FR-EMAIL-003: outside production only allow-listed domains can receive mail. */
class RecipientPolicyTest {

    private static final List<String> DEFAULTS = List.of("*.test", "example.com", "example.org", "example.net", "localhost");

    @Test
    void localAndStagingAllowOnlyTheListedDomains() {
        for (Environment env : new Environment[] {Environment.LOCAL, Environment.STAGING}) {
            RecipientPolicy p = new RecipientPolicy(env, DEFAULTS);
            assertThat(p.allows("a@example.com")).isTrue();
            assertThat(p.allows("a@EXAMPLE.ORG")).isTrue();
            assertThat(p.allows("a@something.test")).isTrue();
            assertThat(p.allows("a@deep.sub.test")).isTrue();
            assertThat(p.allows("a@localhost")).isTrue();

            assertThat(p.allows("a@gmail.com")).isFalse();
            assertThat(p.allows("a@college.edu")).isFalse();
            assertThat(p.allows("a@example.com.evil.io")).isFalse();
            assertThat(p.allows("a@notexample.com")).isFalse();
            assertThat(p.allows("a@sub.example.com")).as("exact entries do not match subdomains").isFalse();
            assertThat(p.allows("a@test")).as("*.test does not match test itself").isFalse();
            assertThat(p.allows("a@mytest")).isFalse();
        }
    }

    @Test
    void anEmptyListBlocksEveryoneOutsideProduction() {
        RecipientPolicy p = new RecipientPolicy(Environment.STAGING, List.of());
        assertThat(p.allows("a@example.com")).isFalse();
    }

    @Test
    void productionAllowsEveryValidAddress() {
        RecipientPolicy p = new RecipientPolicy(Environment.PRODUCTION, DEFAULTS);
        assertThat(p.allows("a@gmail.com")).isTrue();
    }
}