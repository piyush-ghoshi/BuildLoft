package app.buildloft.identity.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** AccountEmail (FR-ID-002) and CurrentAccount (FR-ID-130) without a database. */
class AccountTypesTest {

    @Test
    void addressesAreLowercasedWholeAndInvalidOnesAreRefused() {
        assertThat(AccountEmail.normalize("Student.Name+tag@Example.ORG")).contains("student.name+tag@example.org");
        assertThat(AccountEmail.normalize("a@localhost")).contains("a@localhost");
        for (String invalid : new String[] {null, "", " student@example.org", "student@example.org ", "no-at-sign",
                "ü@example.org", "a@b@example.org", "a\r\n@example.org", "x".repeat(65) + "@example.org"}) {
            assertThat(AccountEmail.normalize(invalid)).as(String.valueOf(invalid)).isEmpty();
            assertThat(AccountEmail.parse(invalid)).as(String.valueOf(invalid)).isEmpty();
        }
    }

    @Test
    void theDeliveryFormKeepsTheLocalPartCasingDotsAndPlusTagAndLowercasesOnlyTheDomain() {
        AccountEmail email = AccountEmail.parse("Student.Name+CV@Example.ORG").orElseThrow();
        assertThat(email.normalized()).isEqualTo("student.name+cv@example.org");
        assertThat(email.delivery()).isEqualTo("Student.Name+CV@example.org");
        AccountEmail gmail = AccountEmail.parse("J.Doe+Jobs@GMail.com").orElseThrow();
        assertThat(gmail.delivery()).as("no provider-specific dot removal or plus stripping").isEqualTo("J.Doe+Jobs@gmail.com");
        assertThat(gmail.normalized()).isEqualTo("j.doe+jobs@gmail.com");
        assertThat(email.toString()).doesNotContainIgnoringCase("student").doesNotContainIgnoringCase("example");
    }

    @Test
    void aPairThatIsNotOneAddressInItsTwoFormsIsRefusedWithoutEchoingIt() {
        String[][] refused = {
                {"alice@example.org", "Bob@example.org"}, // different address
                {"Alice@example.org", "Alice@example.org"}, // lookup form not lowercased
                {"alice@example.org", "Alice@Example.org"}, // delivery domain not lowercased
                {"alice@example.org", null},
                {null, "alice@example.org"},
                {"alice@example.org", "alice@example.org "}};
        for (String[] pair : refused) {
            assertThatThrownBy(() -> new AccountEmail(pair[0], pair[1])).as(String.join("|", String.valueOf(pair[0]),
                    String.valueOf(pair[1]))).isInstanceOf(IllegalArgumentException.class)
                    .message().doesNotContainIgnoringCase("alice").doesNotContainIgnoringCase("bob");
        }
        assertThat(new AccountEmail("alice@example.org", "ALICE@example.org").delivery()).isEqualTo("ALICE@example.org");
    }

    @Test
    void everyCasingOfAnAddressHasTheSameLookupFormAndKeepsItsOwnDeliveryForm() {
        java.util.Random random = new java.util.Random(20261219L);
        String base = "first.last+tag-01@sub.example.org";
        for (int i = 0; i < 500; i++) {
            StringBuilder variant = new StringBuilder();
            for (char c : base.toCharArray()) {
                variant.append(random.nextBoolean() ? Character.toUpperCase(c) : c);
            }
            String raw = variant.toString();
            AccountEmail email = AccountEmail.parse(raw).orElseThrow();
            assertThat(email.normalized()).as(raw).isEqualTo(base);
            String local = raw.substring(0, raw.indexOf('@'));
            assertThat(email.delivery()).as(raw).isEqualTo(local + "@sub.example.org");
        }
    }

    @Test
    void currentAccountIsUnrestrictedOnlyWhenActiveEmailVerifiedAndNoPolicyPending() {
        Instant deletion = Instant.parse("2027-01-30T00:00:00Z");
        assertThat(new CurrentAccount(1, AccountState.ACTIVE, true, false, null).unrestricted()).isTrue();
        assertThat(new CurrentAccount(1, AccountState.ACTIVE, false, false, deletion).unrestricted()).isFalse();
        assertThat(new CurrentAccount(1, AccountState.ACTIVE, true, true, null).unrestricted()).isFalse();
        assertThat(new CurrentAccount(1, AccountState.DISABLED, true, false, null).unrestricted()).isFalse();
        assertThatThrownBy(() -> new CurrentAccount(1, AccountState.ACTIVE, true, false, deletion))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CurrentAccount(1, null, true, false, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void currentAccountCarriesNoAddressOrHashAndTheAccountRowDoesNotPrintThem() {
        Account account = new Account(42, "student@example.org", "Student@example.org", "$argon2id$secret",
                AccountState.ACTIVE, null, Instant.parse("2027-01-30T00:00:00Z"), null, false, 3, Instant.EPOCH, Instant.EPOCH);
        CurrentAccount current = CurrentAccount.of(account);
        assertThat(current.unverifiedDeletionTime()).isEqualTo(Instant.parse("2027-01-30T00:00:00Z"));
        assertThat(current.toString()).doesNotContainIgnoringCase("student").doesNotContain("argon2id");
        assertThat(account.toString()).doesNotContainIgnoringCase("student").doesNotContain("argon2id");
        assertThat(CurrentAccount.class.getRecordComponents()).extracting(c -> c.getName())
                .containsExactly("id", "state", "emailVerified", "policyAcceptancePending", "unverifiedDeletionTime");
    }
}
