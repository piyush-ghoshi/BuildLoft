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
        Account account = new Account(42, "student@example.org", "$argon2id$secret", AccountState.ACTIVE, null,
                Instant.parse("2027-01-30T00:00:00Z"), null, false, 3, Instant.EPOCH, Instant.EPOCH);
        CurrentAccount current = CurrentAccount.of(account);
        assertThat(current.unverifiedDeletionTime()).isEqualTo(Instant.parse("2027-01-30T00:00:00Z"));
        assertThat(current.toString()).doesNotContain("student").doesNotContain("argon2id");
        assertThat(account.toString()).doesNotContain("student").doesNotContain("argon2id");
        assertThat(CurrentAccount.class.getRecordComponents()).extracting(c -> c.getName())
                .containsExactly("id", "state", "emailVerified", "policyAcceptancePending", "unverifiedDeletionTime");
    }
}
