package app.buildloft.jobs;

import java.util.regex.Pattern;

/**
 * Makes error text safe to store and log: no email addresses, URLs or long token-like strings, no control
 * characters, at most 500 characters. Provider and library errors often echo the recipient or a link.
 */
public final class ErrorSanitizer {

    public static final int MAX_LENGTH = 500;

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+'!#$&*/=?^`{|}~-]+@[A-Za-z0-9.-]+");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|ftp)://\\S+");
    private static final Pattern TOKEN = Pattern.compile("\\b[A-Za-z0-9_\\-+/=]{24,}\\b");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^ ]]+");

    private ErrorSanitizer() {}

    public static String sanitize(String text) {
        if (text == null) {
            return null;
        }
        String s = CONTROL.matcher(text).replaceAll(" ");
        s = URL.matcher(s).replaceAll("[url]");
        s = EMAIL.matcher(s).replaceAll("[email]");
        s = TOKEN.matcher(s).replaceAll("[token]");
        s = s.strip();
        return s.length() <= MAX_LENGTH ? s : s.substring(0, MAX_LENGTH);
    }

    /** Class name plus sanitized message. Never includes a stack trace or the cause chain. */
    public static String summarize(Throwable error) {
        String message = error.getMessage();
        String summary = error.getClass().getSimpleName() + (message == null ? "" : ": " + message);
        return sanitize(summary);
    }
}