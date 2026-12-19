package app.buildloft.identity.policy;

/**
 * Separate kinds of policy record (FR-ID-114). Terms acceptance, privacy-notice acknowledgement and age eligibility are
 * never one thing. A purpose-specific legal consent is a further kind, added with a migration that widens the
 * {@code policy_record_kind} check.
 */
public enum PolicyKind {
    TERMS_ACCEPTED,
    PRIVACY_NOTICE_ACKNOWLEDGED,
    AGE_ELIGIBILITY_CONFIRMED
}
