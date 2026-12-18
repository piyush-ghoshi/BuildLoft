package app.buildloft.email;

/**
 * The kind of email. Each type has its own throttle counters, so a flood of one type can never use up the
 * allowance of another (for example verification spam cannot block someone's password reset).
 */
public enum MessageType {
    VERIFICATION(Category.SECURITY),
    PASSWORD_RESET(Category.SECURITY),
    NOTIFICATION(Category.NOTIFICATION),
    /** Operator-initiated and test messages. Treated as security so the notification flag does not hide them. */
    SYSTEM(Category.SECURITY);

    /** SECURITY messages always send. NOTIFICATION messages obey the email notification feature flag (DEC-011). */
    public enum Category {
        SECURITY,
        NOTIFICATION
    }

    private final Category category;

    MessageType(Category category) {
        this.category = category;
    }

    public Category category() {
        return category;
    }
}