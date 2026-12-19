package app.buildloft.identity.password;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Text rules shared by the policy, the blocklist and the hasher (FR-ID-020, FR-ID-021). The frontend applies the same
 * normalization ({@code normalize('NFKC')}) and counts code points ({@code Array.from(...).length}); the shared
 * fixture {@code shared/fixtures/password-policy.json} keeps both sides equal.
 */
public final class PasswordText {

    /**
     * Inputs longer than this many UTF-16 units are refused as too long without normalizing. NFKC composes at most
     * four code points into one (the longest canonical decomposition is four code points), so 4096 units (at least
     * 2048 code points) always normalize to more than 128. It bounds the work a huge body can cause before any other
     * check.
     */
    static final int MAX_RAW_UTF16_UNITS = 4096;

    private PasswordText() {}

    /** NFKC, the form that is counted, compared and hashed. Never trimmed. */
    public static String normalize(String password) {
        return Normalizer.normalize(password, Normalizer.Form.NFKC);
    }

    /**
     * Case-folded comparison form: NFKC, then upper case followed by lower case in the root locale (an approximation
     * of Unicode full case folding that also maps forms such as the German sharp s), then NFKC again.
     */
    public static String fold(String normalized) {
        String folded = normalized.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
        return Normalizer.normalize(folded, Normalizer.Form.NFKC);
    }

    public static int codePoints(String text) {
        return text.codePointCount(0, text.length());
    }

    /**
     * True when the text contains an ASCII control character (U+0000 to U+001F, U+007F) or a surrogate that is not
     * part of a valid pair.
     */
    public static boolean hasInvalidCharacter(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c <= 0x1F || c == 0x7F) {
                return true;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return true;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return true;
            }
        }
        return false;
    }
}
