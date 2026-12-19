package app.buildloft.identity.account;

import java.time.Instant;

/**
 * One account row (FR-ID-140). Internal to the identity module: it holds the address and the password hash, so it
 * never leaves the module and never reaches a response. {@link #toString()} omits both.
 *
 * @param id internal identifier; never in a URL or an API response
 * @param emailNormalized the lowercased lookup key ({@link AccountEmail#normalized()})
 * @param emailDelivery the stored delivery address ({@link AccountEmail#delivery()}); every message for this account
 *     is sent here, never to the address typed in a later request (DEC-027)
 * @param unverifiedDeleteAt fixed deletion time while the email is not verified, null afterwards
 */
public record Account(
        long id,
        String emailNormalized,
        String emailDelivery,
        String passwordHash,
        AccountState state,
        Instant emailVerifiedAt,
        Instant unverifiedDeleteAt,
        Instant expiryWarnedAt,
        boolean policyAcceptancePending,
        long credentialsVersion,
        Instant createdAt,
        Instant updatedAt) {

    public boolean emailVerified() {
        return emailVerifiedAt != null;
    }

    @Override
    public String toString() {
        return "Account[id=" + id + ", state=" + state + ", emailVerified=" + emailVerified()
                + ", policyAcceptancePending=" + policyAcceptancePending + ", credentialsVersion=" + credentialsVersion + "]";
    }
}
