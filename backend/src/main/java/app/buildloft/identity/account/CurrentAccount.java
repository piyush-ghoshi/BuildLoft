package app.buildloft.identity.account;

import java.time.Instant;
import java.util.Objects;

/**
 * The account a request acts for, as later features see it (FR-ID-130). Built from the account row read on every
 * request (subtask 6), never from session contents. It carries no address and no password hash. The identifier is
 * internal: it must not appear in a URL or an API response.
 *
 * @param unverifiedDeletionTime the fixed deletion time while the email is not verified; null once verified
 */
public record CurrentAccount(
        long id,
        AccountState state,
        boolean emailVerified,
        boolean policyAcceptancePending,
        Instant unverifiedDeletionTime) {

    public CurrentAccount {
        Objects.requireNonNull(state, "state");
        if (emailVerified && unverifiedDeletionTime != null) {
            throw new IllegalArgumentException("an email-verified account has no deletion time");
        }
    }

    public static CurrentAccount of(Account account) {
        return new CurrentAccount(account.id(), account.state(), account.emailVerified(),
                account.policyAcceptancePending(), account.emailVerified() ? null : account.unverifiedDeleteAt());
    }

    /**
     * Email verified, no policy acceptance pending and active (glossary "Unrestricted"). Everything else is restricted
     * to the allow-list of FR-ID-131; a disabled account is refused before this type is built (subtask 6).
     */
    public boolean unrestricted() {
        return state == AccountState.ACTIVE && emailVerified && !policyAcceptancePending;
    }
}
