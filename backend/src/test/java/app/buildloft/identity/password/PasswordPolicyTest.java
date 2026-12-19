package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.IdentityProperties;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Exact-match guessability candidates (FR-ID-022): blocklist, email address, local part, domain, service names,
 * generated sequences and repeated units; no substring rule; one generic message.
 */
class PasswordPolicyTest {

    static final String EMAIL = "priya.sharma.cs2027@students.example-college.ac.in";

    private final PasswordBlocklist blocklist = PasswordBlocklist.load(
            new ClassPathResource("identity/test-password-blocklist.txt"), 15, 128);
    private final PasswordPolicy policy = new PasswordPolicy(
            new IdentityProperties.Password(15, 128, IdentityProperties.Password.DEFAULT_BLOCKLIST, List.of()),
            blocklist, List.of("buildloft", "buildloft password", "app.buildloft-staging.example"));

    private Optional<PasswordProblem> check(String password) {
        return policy.check(password, EMAIL);
    }

    @Test
    void theEmailAddressItsLocalPartAndItsDomainAreRefusedExactly() {
        assertThat(check(EMAIL)).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(check("priya.sharma.cs2027")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(check("students.example-college.ac.in")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // case and compatibility forms fold to the same candidate
        assertThat(check("PRIYA.SHARMA.CS2027")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(check("ｐｒｉｙａ.ｓｈａｒｍａ.ｃｓ２０２７")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
    }

    @Test
    void containingTheEmailOrAServiceNameIsNotARefusal() {
        assertThat(check("priya.sharma.cs2027 likes green tea")).isEmpty();
        assertThat(check("my priya.sharma.cs2027 key")).isEmpty();
        assertThat(check(EMAIL + "!")).isEmpty();
        assertThat(check("buildloft password for the lab")).isEmpty();
        assertThat(check("students.example-college.ac.in/2")).isEmpty();
        // without an address in context only the other candidates apply
        assertThat(policy.check("priya.sharma.cs2027", null)).isEmpty();
    }

    @Test
    void serviceNamesAreRefusedExactlyAfterFolding() {
        assertThat(check("BuildLoft Password")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(check("app.buildloft-staging.example")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // shorter than 15 code points: already refused by length
        assertThat(check("buildloft")).contains(PasswordProblem.TOO_SHORT);
    }

    @Test
    void theHostOfThePublicBaseUrlIsAServiceNameCandidate() {
        IdentityProperties.Password settings = new IdentityProperties.Password(15, 128,
                IdentityProperties.Password.DEFAULT_BLOCKLIST, List.of("buildloft"));
        BuildloftProperties app = new BuildloftProperties(BuildloftProperties.Environment.LOCAL,
                "https://Pilot.BuildLoft-Example.org/app", new BuildloftProperties.Features(false, true));
        IdentityProperties identity = new IdentityProperties(new IdentityProperties.Cookie(true),
                new IdentityProperties.Network(List.of(), null), null, null, settings, null, null, null);
        PasswordPolicy configured = new PasswordConfiguration().passwordPolicy(identity, app, PasswordBlocklist.empty());
        assertThat(configured.check("pilot.buildloft-example.org", null)).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(configured.check("pilot.buildloft-example.org rocks", null)).isEmpty();
    }

    @Test
    void blocklistEntriesAreRefusedExactlyAfterFolding() {
        assertThat(blocklist.size()).isEqualTo(4);
        assertThat(check("correct horse battery staple")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(check("Correct Horse Battery Staple")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(check("iloveyouforever123")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // the list held the full-width form; the ASCII form folds to it
        assertThat(check("liverpoolfc1892!")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // sharp s folds to ss
        assertThat(check("STRASSE STRASSE 1")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // not a substring rule
        assertThat(check("correct horse battery staple 2")).isEmpty();
        assertThat(check("my correct horse battery staple")).isEmpty();
    }

    @Test
    void repeatedUnitsOfUpToFourCodePointsAreRefused() {
        for (String unit : List.of("a", " ", "7", "ab", "xy1", "abcd", "🔒", "1a2b")) {
            String password = repeatToCodePoints(unit, 17);
            assertThat(check(password)).as(password).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        }
        // a final partial unit still counts
        assertThat(check("abcabcabcabcabca")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // case does not hide a repetition
        assertThat(check("AbAbabABabababab")).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        // a unit of five is not this rule
        assertThat(check("abcdeabcdeabcde")).isEmpty();
        assertThat(check("maple".repeat(4))).isEmpty();
    }

    @Test
    void generatedSequencesAreRefusedForwardsBackwardsAndWrapped() {
        List<String> predictable = List.of(
                "123456789012345", "1234567890123456789", "012345678901234", "987654321098765",
                "abcdefghijklmnop", "ABCDEFGHIJKLMNOPQRSTUVWXYZ", "zyxwvutsrqponmlkj", "xyzabcdefghijklmno",
                "qwertyuiopasdfghjklzxcvbnm", "qwertyuiopqwertyuiop", "poiuytrewqpoiuytrewq",
                "1234567890qwertyuiop", "asdfghjkl;'asdfghjkl", "1qaz2wsx3edc4rfv", "zaq1xsw2cde3vfr4",
                "!@#$%^&*()_+!@#", "`1234567890-=`12", "qazwsxedcrfvtgbyhn");
        for (String password : predictable) {
            assertThat(check(password)).as(password).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        }
        List<String> fine = List.of("1234567890 my lab key", "abcdefghijklmnop!", "qwertyuiop is a keyboard",
                "13579135791357913", "the quick brown fox");
        for (String password : fine) {
            assertThat(check(password)).as(password).isEmpty();
        }
    }

    @Test
    void ordinaryPassphrasesAreAccepted() {
        for (String password : List.of("correct horse battery staple again", "tulip kettle 9q", "मेरा पासवर्ड लंबा है",
                "Grüße aus München 2027", "  quiet  river  stones  ")) {
            assertThat(check(password)).as(password).isEmpty();
        }
    }

    @Test
    void everyGuessabilityRefusalHasTheSameGenericMessage() {
        List<String> refused = List.of(EMAIL, "priya.sharma.cs2027", "buildloft password", "correct horse battery staple",
                "aaaaaaaaaaaaaaaa", "123456789012345");
        EnumSet<PasswordProblem> problems = EnumSet.noneOf(PasswordProblem.class);
        for (String password : refused) {
            problems.add(check(password).orElseThrow());
        }
        assertThat(problems).containsExactly(PasswordProblem.TOO_EASY_TO_GUESS);
        String message = policy.message(PasswordProblem.TOO_EASY_TO_GUESS);
        assertThat(message).contains("too easy to guess").doesNotContainIgnoringCase("email")
                .doesNotContainIgnoringCase("list").doesNotContainIgnoringCase("sequence")
                .doesNotContainIgnoringCase("repeat");
        assertThat(policy.message(PasswordProblem.TOO_SHORT)).contains("15");
        assertThat(policy.message(PasswordProblem.TOO_LONG)).contains("128");
    }

    @Test
    void randomPassphrasesFromAWordListAreAcceptedAndRandomRunsAreRefused() {
        // Seeded, so a failure is reproducible. Four random words of four or more letters are never a candidate.
        List<String> words = List.of("tulip", "kettle", "violin", "harbor", "pepper", "glacier", "lantern", "otter",
                "meadow", "copper", "saffron", "quartz", "pebble", "monsoon", "falcon", "mango");
        Random random = new Random(20261219L);
        for (int i = 0; i < 500; i++) {
            String password = String.join(" ", words.get(random.nextInt(words.size())),
                    words.get(random.nextInt(words.size())), words.get(random.nextInt(words.size())),
                    words.get(random.nextInt(words.size())));
            assertThat(check(password)).as(password).isEmpty();
        }
        for (int i = 0; i < 500; i++) {
            String sequence = PredictablePasswords.SEQUENCES.get(random.nextInt(PredictablePasswords.SEQUENCES.size()));
            int start = random.nextInt(sequence.length());
            int length = 15 + random.nextInt(114);
            StringBuilder sb = new StringBuilder();
            boolean backwards = random.nextBoolean();
            for (int k = 0; k < length; k++) {
                int index = Math.floorMod(start + (backwards ? -k : k), sequence.length());
                sb.append(sequence.charAt(index));
            }
            assertThat(check(sb.toString())).as(sb.toString()).contains(PasswordProblem.TOO_EASY_TO_GUESS);
        }
    }

    private static String repeatToCodePoints(String unit, int codePoints) {
        int[] cp = unit.codePoints().toArray();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codePoints; i++) {
            sb.appendCodePoint(cp[i % cp.length]);
        }
        return sb.toString();
    }
}
