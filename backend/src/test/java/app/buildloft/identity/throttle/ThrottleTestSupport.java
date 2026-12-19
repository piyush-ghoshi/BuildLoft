package app.buildloft.identity.throttle;

import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.IdentityProperties.Ceiling;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.context.ApplicationContext;

/** Shared helpers for the throttle tests: a settable clock, fresh keys and limits with selected values replaced. */
final class ThrottleTestSupport {

    private static final SecureRandom RANDOM = new SecureRandom();

    private ThrottleTestSupport() {}

    /** A clock the test moves explicitly; the throttle never reads the database clock for window starts. */
    static final class SettableClock extends Clock {
        private volatile Instant now;

        SettableClock(Instant start) {
            this.now = start;
        }

        void set(Instant instant) {
            now = instant;
        }

        void advance(java.time.Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    static byte[] randomKey() {
        byte[] key = new byte[NetworkKeyResolver.KEY_LENGTH];
        RANDOM.nextBytes(key);
        return key;
    }

    /** The defaults with the named limits replaced (names as the record components). */
    static IdentityProperties.Throttle with(IdentityProperties.Throttle d, Map<String, Ceiling> replace) {
        return new IdentityProperties.Throttle(
                replace.getOrDefault("verificationClassPerNetwork", d.verificationClassPerNetwork()),
                replace.getOrDefault("signupPerAddress", d.signupPerAddress()),
                replace.getOrDefault("resendPerAddress", d.resendPerAddress()),
                replace.getOrDefault("resetClassPerNetwork", d.resetClassPerNetwork()),
                replace.getOrDefault("resetPerAddress", d.resetPerAddress()),
                replace.getOrDefault("verifyPerNetwork", d.verifyPerNetwork()),
                replace.getOrDefault("loginAttemptsPerNetwork", d.loginAttemptsPerNetwork()),
                replace.getOrDefault("loginFailuresPerNetwork", d.loginFailuresPerNetwork()),
                replace.getOrDefault("pairFailures", d.pairFailures()),
                replace.getOrDefault("protectedMode", d.protectedMode()),
                replace.getOrDefault("credentialChangesPerAccount", d.credentialChangesPerAccount()),
                d.knownNetworksPerAccount(), d.knownNetworkRetention(), d.batchSize());
    }

    /** A service on the real repository, known networks, grants and events of the context, with its own limits and clock. */
    static ThrottleService service(ApplicationContext context, IdentityProperties.Throttle limits, Clock clock) {
        return new ThrottleService(context.getBean(ThrottleRepository.class), context.getBean(KnownNetworks.class),
                context.getBean(RecoveryGrants.class), context.getBean(app.buildloft.identity.event.SecurityEventRecorder.class),
                limits, clock);
    }
}
