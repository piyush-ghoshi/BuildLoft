package app.buildloft.identity.password;

import app.buildloft.identity.IdentityProperties;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * The password rule (D-03, FR-ID-020 to FR-ID-022). The backend is authoritative; the frontend applies the length and
 * character part of the same rule.
 *
 * <ol>
 *   <li>No ASCII control character and no unpaired surrogate (FR-ID-021).
 *   <li>15 to 128 Unicode code points after NFKC normalization; any other text, spaces included, is allowed and nothing
 *       is trimmed. No composition rule (FR-ID-020).
 *   <li>The normalized, case-folded password must not be exactly one of the candidates: a blocklist entry, the
 *       account's email address, its local part or its domain, a service name, or a generated predictable sequence.
 *       Containing a candidate is fine (FR-ID-022).
 * </ol>
 *
 * <p>Results never include the password, and this class logs nothing (FR-ID-026).
 */
public final class PasswordPolicy {

    private final int minLength;
    private final int maxLength;
    private final PasswordBlocklist blocklist;
    private final Set<String> serviceNames;

    /**
     * @param serviceNames names the password must not be exactly; they get the same normalization and folding
     */
    public PasswordPolicy(IdentityProperties.Password settings, PasswordBlocklist blocklist,
            Collection<String> serviceNames) {
        this.minLength = settings.minLength();
        this.maxLength = settings.maxLength();
        this.blocklist = blocklist;
        Set<String> names = new LinkedHashSet<>();
        for (String name : serviceNames) {
            if (name != null && !name.isBlank()) {
                names.add(PasswordText.fold(PasswordText.normalize(name)));
            }
        }
        this.serviceNames = Set.copyOf(names);
    }

    /**
     * Checks the length and character rule only: the part the frontend applies too (shared fixture).
     */
    public Optional<PasswordProblem> checkFormat(String password) {
        if (password == null) {
            return Optional.of(PasswordProblem.TOO_SHORT);
        }
        if (password.length() > PasswordText.MAX_RAW_UTF16_UNITS) {
            return Optional.of(PasswordProblem.TOO_LONG);
        }
        if (PasswordText.hasInvalidCharacter(password)) {
            return Optional.of(PasswordProblem.INVALID_CHARACTER);
        }
        String normalized = PasswordText.normalize(password);
        if (PasswordText.hasInvalidCharacter(normalized)) {
            return Optional.of(PasswordProblem.INVALID_CHARACTER);
        }
        int count = PasswordText.codePoints(normalized);
        if (count < minLength) {
            return Optional.of(PasswordProblem.TOO_SHORT);
        }
        if (count > maxLength) {
            return Optional.of(PasswordProblem.TOO_LONG);
        }
        return Optional.empty();
    }

    /**
     * The full rule.
     *
     * @param normalizedEmail the account address as stored ({@code AccountEmail.normalize}); may be null when there
     *     is no address in context
     */
    public Optional<PasswordProblem> check(String password, String normalizedEmail) {
        Optional<PasswordProblem> format = checkFormat(password);
        if (format.isPresent()) {
            return format;
        }
        String folded = PasswordText.fold(PasswordText.normalize(password));
        if (blocklist.contains(folded) || serviceNames.contains(folded) || matchesEmail(folded, normalizedEmail)
                || PredictablePasswords.isPredictable(folded)) {
            return Optional.of(PasswordProblem.TOO_EASY_TO_GUESS);
        }
        return Optional.empty();
    }

    /** The user-facing message for a problem, with the configured lengths. */
    public String message(PasswordProblem problem) {
        return problem.message(minLength, maxLength);
    }

    public int minLength() {
        return minLength;
    }

    public int maxLength() {
        return maxLength;
    }

    private static boolean matchesEmail(String folded, String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        String address = PasswordText.fold(PasswordText.normalize(email));
        if (folded.equals(address)) {
            return true;
        }
        int at = address.lastIndexOf('@');
        if (at < 0) {
            return false;
        }
        return folded.equals(address.substring(0, at)) || folded.equals(address.substring(at + 1));
    }
}
