package app.buildloft.identity.account;

import app.buildloft.email.AddressValidator;
import java.util.Locale;
import java.util.Optional;

/**
 * The account form of an email address (FR-ID-002). The Task 3 validator accepts plain ASCII addresses only, and the
 * whole address, local part included, is lowercased, so "Student@Example.org" and "student@example.org" are one
 * account. The database refuses any stored value that is not in this form ({@code account_email_normalized}).
 */
public final class AccountEmail {

    private AccountEmail() {}

    /** The normalized address, or empty when the input is not an address the email layer accepts. */
    public static Optional<String> normalize(String raw) {
        if (raw == null || !AddressValidator.isValid(raw)) {
            return Optional.empty();
        }
        return Optional.of(raw.toLowerCase(Locale.ROOT));
    }
}
