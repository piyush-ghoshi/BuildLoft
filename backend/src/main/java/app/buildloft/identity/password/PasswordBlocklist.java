package app.buildloft.identity.password;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.springframework.core.io.Resource;

/**
 * The bundled or operator-supplied list of compromised passwords (FR-ID-022, FR-ID-023), held in memory as folded
 * entries for exact matching. The file is UTF-8 with one entry per line; lines starting with {@code #} are comments
 * (attribution and the selection record live there and in {@code docs/engineering/password-blocklist.md}). Each entry
 * gets the same normalization as a password and is kept only if it is a valid password of the configured length, so
 * an entry that the length rule already refuses costs no memory.
 *
 * <p>No list is bundled until its licence has been verified (FR-ID-023). A missing resource gives an empty list; the
 * generated and context candidates still apply.
 */
public final class PasswordBlocklist {

    private final Set<String> entries;
    private final String source;
    private final int linesRead;

    private PasswordBlocklist(Set<String> entries, String source, int linesRead) {
        this.entries = Set.copyOf(entries);
        this.source = source;
        this.linesRead = linesRead;
    }

    public static PasswordBlocklist empty() {
        return new PasswordBlocklist(Set.of(), "none", 0);
    }

    /**
     * Loads and filters the list. A resource that does not exist gives an empty list; a resource that exists but
     * cannot be read or is not valid UTF-8 fails, so a broken file is never silently ignored.
     */
    public static PasswordBlocklist load(Resource resource, int minLength, int maxLength) {
        if (resource == null || !resource.exists()) {
            return empty();
        }
        Set<String> entries = new HashSet<>();
        int lines = 0;
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), decoder))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines++;
                if (lines == 1 && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                if (line.length() > PasswordText.MAX_RAW_UTF16_UNITS || PasswordText.hasInvalidCharacter(line)) {
                    continue;
                }
                String normalized = PasswordText.normalize(line);
                int count = PasswordText.codePoints(normalized);
                if (count >= minLength && count <= maxLength) {
                    entries.add(PasswordText.fold(normalized));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("password blocklist " + resource.getDescription() + " could not be read", e);
        }
        return new PasswordBlocklist(entries, resource.getDescription(), lines);
    }

    /** @param folded a password after {@link PasswordText#normalize} and {@link PasswordText#fold} */
    boolean contains(String folded) {
        return entries.contains(folded);
    }

    public int size() {
        return entries.size();
    }

    public int linesRead() {
        return linesRead;
    }

    public String source() {
        return source;
    }
}
