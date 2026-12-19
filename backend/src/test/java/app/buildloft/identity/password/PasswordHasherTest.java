package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.identity.IdentityProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/** Argon2id with the approved parameters, normalization before hashing, and rehash detection (FR-ID-024). */
class PasswordHasherTest {

    static final IdentityProperties.Hash APPROVED =
            new IdentityProperties.Hash(19456, 2, 1, 16, 32, 2, 4, Duration.ofSeconds(2), Duration.ofSeconds(5));

    private final PasswordHasher hasher = new PasswordHasher(APPROVED,
            new HashPermits(2, 4, Duration.ofSeconds(2), Duration.ofSeconds(5)));

    @Test
    void hashesAreArgon2idWithTheApprovedParametersAndAUniqueSalt() {
        String first = hasher.hash("tulip kettle 9q violin");
        String second = hasher.hash("tulip kettle 9q violin");
        assertThat(first).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");
        assertThat(first).isNotEqualTo(second);
        String[] parts = first.split("\\$");
        assertThat(java.util.Base64.getDecoder().decode(parts[4] + "=".repeat((4 - parts[4].length() % 4) % 4)))
                .hasSize(16);
        assertThat(java.util.Base64.getDecoder().decode(parts[5] + "=".repeat((4 - parts[5].length() % 4) % 4)))
                .hasSize(32);
        assertThat(hasher.matches("tulip kettle 9q violin", first)).isTrue();
        assertThat(hasher.matches("tulip kettle 9q violin", second)).isTrue();
        assertThat(hasher.matches("tulip kettle 9q violiN", first)).isFalse();
        assertThat(hasher.matches("tulip kettle 9q violin ", first)).as("no trimming").isFalse();
    }

    @Test
    void theNormalizedFormIsHashedSoEquivalentInputsMatch() {
        String stored = hasher.hash("ｔｕｌｉｐ　ｋｅｔｔｌｅ　９ｑ!");
        assertThat(hasher.matches("tulip kettle 9q!", stored)).isTrue();
        String composed = hasher.hash("café crème brûlée!");
        assertThat(hasher.matches("cafe\u0301 cre\u0300me bru\u0302le\u0301e!", composed)).isTrue();
    }

    @Test
    void weakerStoredParametersNeedARehashAndCurrentOnesDoNot() {
        String current = hasher.hash("tulip kettle 9q violin");
        assertThat(hasher.needsRehash(current)).isFalse();

        String libraryDefault = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode("tulip kettle 9q violin");
        assertThat(libraryDefault).contains("m=16384,t=2,p=1");
        assertThat(hasher.needsRehash(libraryDefault)).isTrue();
        assertThat(hasher.matches("tulip kettle 9q violin", libraryDefault)).as("old hashes still verify").isTrue();

        String fewerIterations = new Argon2PasswordEncoder(16, 32, 1, 19456, 1).encode("x");
        assertThat(hasher.needsRehash(fewerIterations)).isTrue();
        String shorterSalt = new Argon2PasswordEncoder(8, 32, 1, 19456, 2).encode("x");
        assertThat(hasher.needsRehash(shorterSalt)).isTrue();
        String shorterHash = new Argon2PasswordEncoder(16, 16, 1, 19456, 2).encode("x");
        assertThat(hasher.needsRehash(shorterHash)).isTrue();
        String stronger = new Argon2PasswordEncoder(16, 32, 1, 32768, 3).encode("x");
        assertThat(hasher.needsRehash(stronger)).isFalse();

        // a configuration change raises the bar for hashes made under the old one
        PasswordHasher raised = new PasswordHasher(
                new IdentityProperties.Hash(32768, 3, 1, 16, 32, 1, 1, Duration.ofSeconds(2), Duration.ofSeconds(5)),
                new HashPermits(1, 1, Duration.ofSeconds(2), Duration.ofSeconds(5)));
        assertThat(raised.needsRehash(current)).isTrue();
        assertThat(raised.matches("tulip kettle 9q violin", current)).isTrue();
    }

    @Test
    void malformedOrForeignHashesNeverVerifyAndNeverAskForARehash() {
        for (String bad : new String[] {null, "", "plain", "$2a$10$abcdefghijklmnopqrstuv",
                "$argon2id$v=19$m=19456,t=2,p=1$", "$argon2id$v=19$m=19456,t=2,p=1$AAAA$A",
                "$argon2id$v=19$m=99999999999,t=2,p=1$AAAAAAAAAAAAAAAAAAAAAA$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                "$argon2id$v=19$m=19456,t=2,p=1$" + "A".repeat(600)}) {
            assertThat(hasher.matches("tulip kettle 9q violin", bad)).as(String.valueOf(bad)).isFalse();
            assertThat(hasher.needsRehash(bad)).as(String.valueOf(bad)).isFalse();
        }
        assertThat(hasher.matches(null, hasher.hash("tulip kettle 9q violin"))).isFalse();
    }
}
