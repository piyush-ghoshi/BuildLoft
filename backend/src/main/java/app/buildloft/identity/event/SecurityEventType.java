package app.buildloft.identity.event;

/**
 * The security events of FR-ID-110 (and the notice failure of design "Security notice"). The type is the whole
 * description: events have no free-text field, so a password, token, address or session identifier has nowhere to go.
 * The constants are written by later subtasks; the database checks only their format, so adding one needs no migration.
 */
public enum SecurityEventType {
    SIGN_UP,
    EMAIL_VERIFIED,
    VERIFICATION_REFUSED,
    ACCOUNT_REMOVED_NOT_ME,
    ACCOUNT_REMOVED_EXPIRED,
    ACCOUNT_REMOVED_REREGISTRATION,
    EXPIRY_WARNING_SENT,
    LOGIN_SUCCEEDED,
    LOGIN_FAILED,
    RECOVERY_LOGIN,
    LOGOUT,
    LOGOUT_OTHERS,
    LOGOUT_EVERYWHERE,
    RESET_REQUESTED,
    RESET_COMPLETED,
    PASSWORD_CHANGED,
    SECURITY_NOTICE_NOT_QUEUED,
    POLICY_RECORDS_VOIDED,
    POLICIES_ACCEPTED,
    THROTTLED,
    PROTECTED_MODE_TRIGGERED,
    SESSION_ENDED_VERSION_MISMATCH
}
