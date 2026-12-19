package app.buildloft.identity.account;

import app.buildloft.email.AddressValidator;
import java.util.Locale;
import java.util.Optional;

/**
 * The two account forms of one email address (FR-ID-002, DEC-027).
 *
 * <ul>
 *   <li>{@code normalized}: the whole address lowercased, local part included. It is the lookup key and the unique,
 *       case-insensitive identity: "Student@Example.org" and "student@example.org" are one account. The database refuses
 *       a stored value that is not in this form ({@code account_email_normalized}).
 *   <li>{@code delivery}: the address as accepted at registration with only the domain lowercased (the Task 3
 *       {@link AddressValidator#normalize} form). Every message for the account goes here. The database requires it
 *       to lowercase to {@code normalized} ({@code account_email_delivery}).
 * </ul>
 *
 * <p>No provider-specific transformation is applied: dots and plus tags are kept. A mailbox whose provider treats
 * local-part case as significant is still one account per case-insensitive address; a later request typed in another
 * casing finds that account and its mail still goes to the stored delivery address.
 *
 * <p>The Task 3 validator accepts plain ASCII addresses only. {@link #toString()} omits both addresses.
 */
public record AccountEmail(String normalized, String delivery) {

    /** Refuses a pair that is not one address in its two forms. The addresses are never put into the message. */
    public AccountEmail {
        if (delivery == null || !AddressValidator.isValid(delivery) || !AddressValidator.normalize(delivery).equals(delivery)
                || normalized == null || !normalized.equals(delivery.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("not an account address pair");
        }
    }

    /** Both forms, or empty when the input is not an address the email layer accepts. */
    public static Optional<AccountEmail> parse(String raw) {
        if (raw == null || !AddressValidator.isValid(raw)) {
            return Optional.empty();
        }
        return Optional.of(new AccountEmail(raw.toLowerCase(Locale.ROOT), AddressValidator.normalize(raw)));
    }

    /** The lookup form only, or empty when the input is not an address the email layer accepts. */
    public static Optional<String> normalize(String raw) {
        return parse(raw).map(AccountEmail::normalized);
    }

    @Override
    public String toString() {
        return "AccountEmail[redacted]";
    }
}
