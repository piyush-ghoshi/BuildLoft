package app.buildloft.identity.password;

/**
 * Why a password was refused. The messages are safe to show and never say which guessability rule matched
 * (FR-ID-022). Nothing here carries the password. {@link PasswordPolicy#message(PasswordProblem)} fills in the
 * configured lengths.
 */
public enum PasswordProblem {
    TOO_SHORT("Use at least %d characters. A few unrelated words or a short sentence works well."),
    TOO_LONG("Use at most %2$d characters."),
    INVALID_CHARACTER("The password contains a character that cannot be used, such as a tab or a line break."),
    TOO_EASY_TO_GUESS(
            "This password is too easy to guess. Try a few unrelated words, or let a password manager create one.");

    private final String template;

    PasswordProblem(String template) {
        this.template = template;
    }

    String message(int minLength, int maxLength) {
        return String.format(java.util.Locale.ROOT, template, minLength, maxLength);
    }
}
