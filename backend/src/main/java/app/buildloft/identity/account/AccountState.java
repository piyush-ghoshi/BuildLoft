package app.buildloft.identity.account;

/** Account state (FR-ID-140). A disabled account loses access on its next request (FR-ID-037). */
public enum AccountState {
    ACTIVE,
    DISABLED
}
