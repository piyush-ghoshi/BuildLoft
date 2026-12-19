package app.buildloft.identity.throttle;

/**
 * The result of {@link ThrottleService#admitLogin}: the attempt may verify a password. Passed back to
 * {@link ThrottleService#recordLoginFailure} or {@link ThrottleService#completeLogin} so they know how the attempt
 * passed protected mode.
 *
 * @param protectedMode the account key was in protected mode when the attempt was admitted
 * @param needsGrant protected mode was active and the network is not known for the account, so the attempt passed only
 *     because it presented a usable recovery grant; a successful login must then consume that grant
 * @param grantValue the usable recovery grant the attempt presented, or null. Never logged ({@link #toString()})
 */
public record LoginAdmission(boolean protectedMode, boolean needsGrant, String grantValue) {

    @Override
    public String toString() {
        return "LoginAdmission[protectedMode=" + protectedMode + ", needsGrant=" + needsGrant + ", grant="
                + (grantValue == null ? "none" : "presented") + "]";
    }
}
