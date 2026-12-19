package app.buildloft.identity.password;

import java.util.List;

/**
 * Generated candidates (FR-ID-022), computed instead of stored. A folded password is predictable when, as a whole:
 *
 * <ul>
 *   <li>it repeats one unit of one to four code points from start to end ({@code aaaa...}, {@code abab...},
 *       {@code abcdabcd...}; a final partial unit counts, so {@code abcabcabcabcabca} is predictable); or
 *   <li>it walks one of the sequences below forwards or backwards, wrapping at the end ({@code 1234567890123},
 *       {@code abcdefghijklmnop}, {@code qwertyuiopasdfg}, {@code 1qaz2wsx3edc4rfv}).
 * </ul>
 *
 * <p>Only whole-password matches count. A password that merely contains such a run is accepted.
 */
final class PredictablePasswords {

    /** Longest repeated unit that is refused (FR-ID-022: "a unit of up to four characters"). */
    static final int MAX_UNIT = 4;

    /** Lower-case sequences; each is treated as a cycle. */
    static final List<String> SEQUENCES = List.of(
            "0123456789",
            "abcdefghijklmnopqrstuvwxyz",
            // keyboard rows (US layout): letters only, with their punctuation, and swept in order
            "qwertyuiop",
            "asdfghjkl",
            "zxcvbnm",
            "`1234567890-=",
            "qwertyuiop[]\\",
            "asdfghjkl;'",
            "zxcvbnm,./",
            "!@#$%^&*()_+",
            "qwertyuiopasdfghjklzxcvbnm",
            "1234567890qwertyuiopasdfghjklzxcvbnm",
            // keyboard columns, top down and bottom up
            "1qaz2wsx3edc4rfv5tgb6yhn7ujm8ik,9ol.0p;/",
            "zaq1xsw2cde3vfr4bgt5nhy6mju7,ki8.lo9/;p0",
            "qazwsxedcrfvtgbyhnujmikolp");

    private static final List<int[]> SEQUENCE_CODE_POINTS =
            SEQUENCES.stream().map(s -> s.codePoints().toArray()).toList();

    private PredictablePasswords() {}

    static boolean isPredictable(String folded) {
        int[] cp = folded.codePoints().toArray();
        if (cp.length == 0) {
            return true;
        }
        return repeatsShortUnit(cp) || walksSequence(cp);
    }

    static boolean repeatsShortUnit(int[] cp) {
        for (int unit = 1; unit <= MAX_UNIT && unit < cp.length; unit++) {
            boolean periodic = true;
            for (int i = unit; i < cp.length && periodic; i++) {
                periodic = cp[i] == cp[i - unit];
            }
            if (periodic) {
                return true;
            }
        }
        return false;
    }

    static boolean walksSequence(int[] cp) {
        for (int[] sequence : SEQUENCE_CODE_POINTS) {
            for (int start = 0; start < sequence.length; start++) {
                if (sequence[start] != cp[0]) {
                    continue;
                }
                if (walks(cp, sequence, start, 1) || walks(cp, sequence, start, -1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean walks(int[] cp, int[] sequence, int start, int step) {
        int n = sequence.length;
        for (int i = 0; i < cp.length; i++) {
            int index = Math.floorMod(start + step * i, n);
            if (sequence[index] != cp[i]) {
                return false;
            }
        }
        return true;
    }
}
