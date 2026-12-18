package app.buildloft.email;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Validated email settings (prefix {@code buildloft.email}). Nothing here names a domain: the sender address
 * and link base URL are configuration with no default outside the local profile (DEC-017). Production
 * strictness (no logging provider, TLS, https links, a hash secret) is enforced by {@link EmailProductionGuard}.
 */
@ConfigurationProperties(prefix = "buildloft.email")
public record EmailProperties(
        @DefaultValue("none") Provider provider,
        String fromAddress,
        String fromName,
        String linkBaseUrl,
        @DefaultValue Smtp smtp,
        @DefaultValue({"*.test", "example.com", "example.org", "example.net", "localhost"}) List<String> allowedRecipientDomains,
        @DefaultValue Throttle throttle,
        String hashSecret,
        @DefaultValue Retention retention,
        @DefaultValue Breaker breaker) {

    public enum Provider {
        /** Sends nothing. The default. */
        NONE,
        /** Writes the message id and nothing else to the log. Development only. */
        LOG,
        SMTP,
        /** Keeps messages in memory. Tests only. */
        RECORDING
    }

    public EmailProperties {
        require(provider != null, "buildloft.email.provider must be none, log, smtp or recording");
        require(allowedRecipientDomains != null && allowedRecipientDomains.stream().allMatch(d -> d != null && !d.isBlank()),
                "buildloft.email.allowed-recipient-domains must not contain blank entries");
        allowedRecipientDomains = List.copyOf(allowedRecipientDomains);
        require(fromName == null || (fromName.length() <= 100 && fromName.chars().noneMatch(c -> c < 32 || c == 127)),
                "buildloft.email.from-name must be at most 100 characters without control characters");
        require(fromAddress == null || AddressValidator.isValid(fromAddress),
                "buildloft.email.from-address must be a valid email address");
    }

    /** Total time a send may take, used to check the job lease is long enough. */
    public Duration totalSendTimeout() {
        return smtp.connectTimeout().plus(smtp.readTimeout()).plus(smtp.writeTimeout());
    }

    public record Smtp(
            String host,
            @DefaultValue("587") int port,
            String username,
            String password,
            @DefaultValue("true") boolean starttls,
            @DefaultValue("5s") Duration connectTimeout,
            @DefaultValue("10s") Duration readTimeout,
            @DefaultValue("10s") Duration writeTimeout) {

        public Smtp {
            require(port >= 1 && port <= 65535, "buildloft.email.smtp.port must be 1 to 65535");
            require(bounded(connectTimeout), "buildloft.email.smtp.connect-timeout must be 100 ms to 2 min");
            require(bounded(readTimeout), "buildloft.email.smtp.read-timeout must be 100 ms to 2 min");
            require(bounded(writeTimeout), "buildloft.email.smtp.write-timeout must be 100 ms to 2 min");
        }

        private static boolean bounded(Duration d) {
            return d != null && d.compareTo(Duration.ofMillis(100)) >= 0 && d.compareTo(Duration.ofMinutes(2)) <= 0;
        }

        // The password must never appear in a log line or an exception that prints this record.
        @Override
        public String toString() {
            return "Smtp[host=" + host + ", port=" + port + ", username=" + (username == null ? null : "***") + ", password=***]";
        }
    }

    /**
     * Per message type limits. A null entry uses the default for that type. The recipient limit is the founder's
     * starting value of five per address per hour; the requester and global defaults are provisional and need real
     * data (see design.md).
     */
    public record Throttle(Limits verification, Limits passwordReset, Limits notification, Limits system) {

        public Limits forType(MessageType type) {
            return switch (type) {
                case VERIFICATION -> verification != null ? verification : new Limits(5, 20, 500);
                case PASSWORD_RESET -> passwordReset != null ? passwordReset : new Limits(5, 10, 300);
                case NOTIFICATION -> notification != null ? notification : new Limits(5, 20, 200);
                case SYSTEM -> system != null ? system : new Limits(5, 10, 50);
            };
        }
    }

    /** Accepted messages allowed per hour. */
    public record Limits(int recipientPerHour, int requesterPerHour, int globalPerHour) {

        public Limits {
            require(recipientPerHour >= 1 && recipientPerHour <= 100_000, "buildloft.email.throttle.*.recipient-per-hour must be 1 to 100000");
            require(requesterPerHour >= 1 && requesterPerHour <= 100_000, "buildloft.email.throttle.*.requester-per-hour must be 1 to 100000");
            require(globalPerHour >= 1 && globalPerHour <= 1_000_000, "buildloft.email.throttle.*.global-per-hour must be 1 to 1000000");
        }
    }

    public record Retention(
            @DefaultValue("14d") Duration finished,
            @DefaultValue("24h") Duration hashRetention,
            @DefaultValue("5000") int batchSize) {

        public Retention {
            require(finished != null && finished.compareTo(Duration.ofDays(1)) >= 0,
                    "buildloft.email.retention.finished must be at least 1 day");
            require(hashRetention != null && hashRetention.compareTo(Duration.ofHours(2)) >= 0,
                    "buildloft.email.retention.hash-retention must be at least 2 hours (the throttle window is 1 hour)");
            require(batchSize >= 1 && batchSize <= 50_000, "buildloft.email.retention.batch-size must be 1 to 50000");
        }
    }

    public record Breaker(@DefaultValue("5") int failureThreshold, @DefaultValue("5m") Duration openDuration) {

        public Breaker {
            require(failureThreshold >= 1 && failureThreshold <= 1000, "buildloft.email.breaker.failure-threshold must be 1 to 1000");
            require(openDuration != null && openDuration.compareTo(Duration.ofSeconds(1)) >= 0
                            && openDuration.compareTo(Duration.ofHours(6)) <= 0,
                    "buildloft.email.breaker.open-duration must be 1 s to 6 h");
        }
    }

    // The hash secret must never appear in a log line or an exception that prints this record.
    @Override
    public String toString() {
        return "EmailProperties[provider=" + provider + ", from=" + (fromAddress == null ? null : "set") + ", secrets=hidden]";
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}