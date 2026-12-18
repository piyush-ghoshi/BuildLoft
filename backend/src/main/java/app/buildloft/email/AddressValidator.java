package app.buildloft.email;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Strict recipient validation, deliberately narrower than the full email grammar. It accepts one plain ASCII
 * address, without quoted local parts, comments, display names, group syntax or international characters.
 * That rules out header injection (no CR, LF or NUL can pass) and multi-recipient tricks (no comma, semicolon
 * or space can pass). A few legal but exotic addresses are refused on purpose; refusing them is safer than
 * parsing them.
 */
public final class AddressValidator {

    public static final int MAX_LENGTH = 254;
    private static final int MAX_LOCAL = 64;

    private static final Pattern LOCAL = Pattern.compile("[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*");
    private static final Pattern DOMAIN = Pattern.compile(
            "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?|localhost");

    private AddressValidator() {}

    public static boolean isValid(String address) {
        if (address == null || address.isEmpty() || address.length() > MAX_LENGTH) {
            return false;
        }
        int at = address.indexOf('@');
        if (at <= 0 || at != address.lastIndexOf('@') || at > MAX_LOCAL) {
            return false;
        }
        return LOCAL.matcher(address.substring(0, at)).matches() && DOMAIN.matcher(address.substring(at + 1)).matches();
    }

    /** Lowercases the domain; the local part is kept exactly as given. Call only after {@link #isValid}. */
    public static String normalize(String address) {
        int at = address.indexOf('@');
        return address.substring(0, at) + "@" + address.substring(at + 1).toLowerCase(Locale.ROOT);
    }

    public static String domainOf(String address) {
        return address.substring(address.indexOf('@') + 1).toLowerCase(Locale.ROOT);
    }

    /** True if the text contains a character that could end a header line or smuggle another header. */
    public static boolean hasHeaderUnsafeCharacter(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n' || c == 0) {
                return true;
            }
        }
        return false;
    }
}