package app.buildloft.identity.throttle;

import app.buildloft.email.EmailProperties;
import app.buildloft.email.MessageType;
import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.IdentityProperties.Ceiling;
import java.util.ArrayList;
import java.util.List;

/**
 * The startup check of FR-ID-177 (design "Email allowances"): every identity endpoint limit is reached before the email
 * layer's cap for the same email class, so the email layer never silently drops a request the endpoint accepted.
 *
 * <ul>
 *   <li>(a) For a class with a requester key, the network-key ceiling over every endpoint that produces the class, as
 *       its most per sliding hour, is at most 80 % of the email requester cap of the class.
 *   <li>(b) The per-address ceilings of every user-triggered producer of the class, summed as their most per hour,
 *       plus the system messages of the class per hour, are at most the email per-recipient cap. In the words of
 *       FR-ID-177: lower than the cap by at least the number of system messages.
 * </ul>
 *
 * <p>The classes are listed in {@link #classes}. ACCOUNT_NOTICE (no requester key, so only rule (b)) is added there by
 * subtask 5 together with its message type.
 */
public final class EmailAllowances {

    /** Rule (a): endpoint ceilings at most this share of the requester cap. */
    static final double REQUESTER_SHARE = 0.8;

    /**
     * One email class as identity produces it.
     *
     * @param networkCeiling the ceiling per network key shared by every producer of the class, or null when the class
     *     carries no requester key
     * @param perAddress the per-address ceilings of the user-triggered producers
     * @param systemPerHour messages of the class the system sends to one address per hour on its own
     */
    record EmailClass(MessageType type, String networkProperty, Ceiling networkCeiling, List<String> addressProperties,
            List<Ceiling> perAddress, int systemPerHour) {}

    private EmailAllowances() {}

    static List<EmailClass> classes(IdentityProperties.Throttle t) {
        return List.of(
                // Sign-up (new and existing address) and resend; the expiry warning is the one system message.
                new EmailClass(MessageType.VERIFICATION, "verification-class-per-network", t.verificationClassPerNetwork(),
                        List.of("signup-per-address", "resend-per-address"),
                        List.of(t.signupPerAddress(), t.resendPerAddress()), 1),
                new EmailClass(MessageType.PASSWORD_RESET, "reset-class-per-network", t.resetClassPerNetwork(),
                        List.of("reset-per-address"), List.of(t.resetPerAddress()), 0));
    }

    public static List<String> violations(IdentityProperties.Throttle throttle, EmailProperties.Throttle email) {
        List<String> problems = new ArrayList<>();
        for (EmailClass c : classes(throttle)) {
            EmailProperties.Limits caps = email.forType(c.type());
            if (c.networkCeiling() != null) {
                long perHour = c.networkCeiling().maxPerHour();
                double allowed = REQUESTER_SHARE * caps.requesterPerHour();
                if (perHour > allowed) {
                    problems.add("buildloft.identity.throttle." + c.networkProperty() + " (" + c.networkCeiling()
                            + ", up to " + perHour + " per hour) must be at most 80 % of the " + c.type()
                            + " email requester cap (" + caps.requesterPerHour() + " per hour, so at most "
                            + (long) Math.floor(allowed) + ")");
                }
            }
            long sum = c.perAddress().stream().mapToLong(Ceiling::maxPerHour).sum();
            if (sum + c.systemPerHour() > caps.recipientPerHour()) {
                problems.add("buildloft.identity.throttle." + String.join(" + ", c.addressProperties()) + " (up to " + sum
                        + " per hour) plus " + c.systemPerHour() + " system message(s) per hour must be at most the "
                        + c.type() + " email per-recipient cap (" + caps.recipientPerHour() + " per hour)");
            }
        }
        return problems;
    }

    /** Throws one exception listing every violation. */
    public static void check(IdentityProperties.Throttle throttle, EmailProperties.Throttle email) {
        List<String> problems = violations(throttle, email);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Identity throttles do not fit the email allowances (FR-ID-177): "
                    + String.join("; ", problems));
        }
    }
}
