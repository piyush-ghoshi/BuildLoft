package app.buildloft.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** SEC-EMAIL-003: stored error text carries no address, link or token and is at most 500 characters. */
class ErrorSanitizerTest {

    @Test
    void removesEmailAddresses() {
        String s = ErrorSanitizer.sanitize("550 5.1.1 <alice.smith+tag@example.org>: recipient rejected for bob@mail.example.com");
        assertThat(s).doesNotContain("alice").doesNotContain("bob").doesNotContain("@");
        assertThat(s).contains("[email]");
    }

    @Test
    void removesUrlsIncludingTheirQueryTokens() {
        String s = ErrorSanitizer.sanitize("failed to render https://app.example.test/verify?token=abcDEF123456 now");
        assertThat(s).doesNotContain("token=").doesNotContain("https://").contains("[url]");
    }

    @Test
    void removesLongTokenLikeStrings() {
        String s = ErrorSanitizer.sanitize("bad credential AbCdEfGhIjKlMnOpQrStUvWxYz0123456789 rejected");
        assertThat(s).doesNotContain("AbCdEf").contains("[token]");
    }

    @Test
    void keepsShortOrdinaryWords() {
        assertThat(ErrorSanitizer.sanitize("Connection timed out after 10 s")).isEqualTo("Connection timed out after 10 s");
    }

    @Test
    void stripsControlCharactersAndCutsTo500() {
        String s = ErrorSanitizer.sanitize("line1\r\nline2\u0000" + "x ".repeat(1000));
        assertThat(s).hasSizeLessThanOrEqualTo(500).doesNotContain("\r").doesNotContain("\n").doesNotContain("\u0000");
    }

    @Test
    void summarizeUsesTheClassNameAndNeverTheStackOrCause() {
        Exception e = new IllegalStateException("send to carol@example.com failed", new RuntimeException("secret-cause-text"));
        String s = ErrorSanitizer.summarize(e);
        assertThat(s).startsWith("IllegalStateException: send to [email] failed").doesNotContain("carol").doesNotContain("secret-cause");
    }

    @Test
    void nullStaysNull() {
        assertThat(ErrorSanitizer.sanitize(null)).isNull();
        assertThat(ErrorSanitizer.summarize(new RuntimeException())).isEqualTo("RuntimeException");
    }
}