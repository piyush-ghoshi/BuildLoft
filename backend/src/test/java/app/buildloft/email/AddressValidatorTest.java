package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** FR-EMAIL-007: one plain address, and nothing that can inject a header or a second recipient. */
class AddressValidatorTest {

    @Test
    void acceptsOrdinaryAddresses() {
        for (String ok : List.of("alice@example.com", "a.b+tag@sub.example.co.in", "x_y-z@mail.example.org",
                "UPPER@EXAMPLE.COM", "a@localhost", "o'brien@example.com", "1234567890@example.com")) {
            assertThat(AddressValidator.isValid(ok)).as(ok).isTrue();
        }
    }

    @Test
    void rejectsHeaderInjectionAndMultipleRecipients() {
        for (String bad : List.of(
                "a@b.com\r\nBcc: victim@example.com",
                "a@b.com\nBcc: victim@example.com",
                "a@b.com\u0000",
                "a@b.com,c@d.com",
                "a@b.com;c@d.com",
                "a@b.com c@d.com",
                "a b@example.com",
                "<a@b.com>",
                "Alice <a@b.com>",
                "\"quoted\"@example.com",
                "a@b.com (comment)",
                "a@@b.com",
                "a@b@c.com",
                "@example.com",
                "a@",
                "a@b",
                "a@.example.com",
                "a@example..com",
                "a..b@example.com",
                ".a@example.com",
                "a.@example.com",
                "a@-example.com",
                "a@example-.com",
                "a@exam_ple.com",
                "ünï@example.com",
                "a@exämple.com",
                "",
                " ",
                "a@b.com ")) {
            assertThat(AddressValidator.isValid(bad)).as("should reject: " + bad.replace("\r", "\\r").replace("\n", "\\n").replace("\u0000", "\\0")).isFalse();
        }
        assertThat(AddressValidator.isValid(null)).isFalse();
    }

    @Test
    void enforcesLengthLimits() {
        assertThat(AddressValidator.isValid("a".repeat(64) + "@example.com")).isTrue();
        assertThat(AddressValidator.isValid("a".repeat(65) + "@example.com")).isFalse();
        String domain = ("d".repeat(60) + ".").repeat(4) + "com"; // 4 labels of 60 + "com" is 247 characters
        assertThat(AddressValidator.isValid("a@" + domain)).isTrue();
        assertThat(AddressValidator.isValid("a".repeat(10) + "@" + domain)).isFalse(); // over 254 in total
    }

    @Test
    void normalizeLowercasesTheDomainAndKeepsTheLocalPart() {
        assertThat(AddressValidator.normalize("Alice.Smith@EXAMPLE.Com")).isEqualTo("Alice.Smith@example.com");
        assertThat(AddressValidator.domainOf("Alice@Sub.Example.COM")).isEqualTo("sub.example.com");
    }

    @Test
    void detectsHeaderUnsafeCharacters() {
        assertThat(AddressValidator.hasHeaderUnsafeCharacter("fine value")).isFalse();
        assertThat(AddressValidator.hasHeaderUnsafeCharacter("line\nbreak")).isTrue();
        assertThat(AddressValidator.hasHeaderUnsafeCharacter("carriage\rreturn")).isTrue();
        assertThat(AddressValidator.hasHeaderUnsafeCharacter("nul\u0000byte")).isTrue();
    }
}