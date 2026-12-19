package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

/** Loading and filtering of the optional blocklist resource (FR-ID-022, FR-ID-023). */
class PasswordBlocklistTest {

    @Test
    void entriesAreNormalizedFoldedAndFilteredToTheAllowedLengths() {
        PasswordBlocklist list = PasswordBlocklist.load(new ClassPathResource("identity/test-password-blocklist.txt"),
                15, 128);
        // two spellings of one entry, three others; comments, a short entry, a tab entry and a 134-character entry
        // are dropped
        assertThat(list.size()).isEqualTo(4);
        assertThat(list.linesRead()).isEqualTo(11);
        assertThat(list.contains("correct horse battery staple")).isTrue();
        assertThat(list.contains("iloveyouforever123")).isTrue();
        assertThat(list.contains("liverpoolfc1892!")).isTrue();
        assertThat(list.contains("strasse strasse 1")).isTrue();
        assertThat(list.contains("password123")).isFalse();
        assertThat(list.contains("Correct Horse Battery Staple")).as("stored folded only").isFalse();
    }

    @Test
    void aMissingResourceIsAnEmptyListAndTheDefaultLocationHoldsNoListYet() {
        assertThat(PasswordBlocklist.load(new ClassPathResource("identity/does-not-exist.txt"), 15, 128).size()).isZero();
        assertThat(PasswordBlocklist.load(null, 15, 128).size()).isZero();
        // No list is bundled until its licence is verified (docs/engineering/password-blocklist.md).
        assertThat(new ClassPathResource("identity/password-blocklist.txt").exists()).isFalse();
    }

    @Test
    void aByteOrderMarkIsIgnoredAndInvalidUtf8FailsLoudly() {
        byte[] withBom = "\uFEFFcorrect horse battery staple\n".getBytes(StandardCharsets.UTF_8);
        assertThat(PasswordBlocklist.load(new ByteArrayResource(withBom), 15, 128).contains("correct horse battery staple"))
                .isTrue();
        byte[] invalid = {'a', 'b', (byte) 0xC3, (byte) 0x28, '\n'};
        assertThatThrownBy(() -> PasswordBlocklist.load(new ByteArrayResource(invalid), 15, 128))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("could not be read");
    }
}
