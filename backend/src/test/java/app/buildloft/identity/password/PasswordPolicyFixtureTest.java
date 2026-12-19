package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.identity.IdentityProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shared fixture {@code shared/fixtures/password-policy.json} (FR-ID-020, FR-ID-021): the same file the frontend
 * tests read (subtask 10). Every case must give the expected outcome and, where stated, the expected code point count
 * after NFKC. Accepted cases must also pass the full rule, so the file never teaches a weak example.
 */
class PasswordPolicyFixtureTest {

    static final Path FIXTURE = Path.of("..", "shared", "fixtures", "password-policy.json");

    private final PasswordPolicy policy = new PasswordPolicy(
            new IdentityProperties.Password(15, 128, IdentityProperties.Password.DEFAULT_BLOCKLIST, List.of("buildloft")),
            PasswordBlocklist.empty(), List.of("buildloft"));

    record Case(String name, String password, String expected, Integer normalizedCodePoints) {}

    static List<Case> cases() throws Exception {
        JsonNode root = JsonMapper.builder().build().readTree(Files.readString(FIXTURE));
        List<Case> cases = new ArrayList<>();
        for (JsonNode c : root.get("cases")) {
            String password;
            if (c.has("password")) {
                password = c.get("password").asString();
            } else {
                StringBuilder sb = new StringBuilder();
                for (JsonNode part : c.get("parts")) {
                    sb.append(part.get(0).asString().repeat(part.get(1).asInt()));
                }
                password = sb.toString();
            }
            Integer count = c.has("normalizedCodePoints") ? c.get("normalizedCodePoints").asInt() : null;
            cases.add(new Case(c.get("name").asString(), password, c.get("expected").asString(), count));
        }
        return cases;
    }

    @Test
    void theFixtureStatesTheConfiguredRule() throws Exception {
        JsonNode rule = JsonMapper.builder().build().readTree(Files.readString(FIXTURE)).get("rule");
        assertThat(rule.get("minCodePoints").asInt()).isEqualTo(policy.minLength());
        assertThat(rule.get("maxCodePoints").asInt()).isEqualTo(policy.maxLength());
        assertThat(rule.get("maxRawUtf16Units").asInt()).isEqualTo(PasswordText.MAX_RAW_UTF16_UNITS);
        assertThat(rule.get("normalization").asString()).isEqualTo("NFKC");
        assertThat(rule.get("trim").asBoolean()).isFalse();
    }

    @Test
    void everySharedCaseGivesTheExpectedOutcome() throws Exception {
        List<Case> cases = cases();
        assertThat(cases).hasSizeGreaterThanOrEqualTo(30);
        assertThat(cases).extracting(Case::expected).contains("accepted", "too_short", "too_long", "invalid_character");
        for (Case c : cases) {
            Optional<PasswordProblem> format = policy.checkFormat(c.password());
            String outcome = format.map(p -> p.name().toLowerCase(Locale.ROOT)).orElse("accepted");
            assertThat(outcome).as(c.name()).isEqualTo(c.expected());
            if (c.normalizedCodePoints() != null) {
                assertThat(PasswordText.codePoints(PasswordText.normalize(c.password())))
                        .as(c.name() + " code points after NFKC").isEqualTo(c.normalizedCodePoints());
            }
            if (c.expected().equals("accepted")) {
                assertThat(policy.check(c.password(), "someone@example.org")).as(c.name() + " full rule").isEmpty();
            }
        }
    }

    @Test
    void theRawInputIsNeverTrimmed() {
        assertThat(PasswordText.normalize("  leading and trailing  ")).isEqualTo("  leading and trailing  ");
        assertThat(policy.checkFormat(" tulip kettle 9")).isEmpty();
        assertThat(policy.checkFormat("tulip kettle 9")).contains(PasswordProblem.TOO_SHORT);
    }
}
