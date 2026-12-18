package app.buildloft.email;

import app.buildloft.BuildloftBackendApplication;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A second copy of the real application, started as its own operating-system process by
 * {@link ProcessKillRecoveryTest} so the test can kill it for real. It runs the real job worker, the real send
 * handler and the real PostgreSQL schema; only the provider is replaced by one that writes each accepted message
 * id to a file, which stands in for "the provider has the message".
 *
 * <p>Mode {@code hang}: record the message as accepted, then block forever (the process is killed there).
 * Mode {@code ok}: record it and succeed.
 */
public final class KillTestChild {

    private KillTestChild() {}

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(BuildloftBackendApplication.class, ChildConfiguration.class);
        app.run(args);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ChildConfiguration {

        @Bean
        @Primary
        EmailSender killTestSender() {
            Path accepted = Path.of(System.getProperty("killtest.acceptedFile"));
            boolean hang = "hang".equals(System.getProperty("killtest.mode"));
            return email -> {
                try {
                    // The provider has accepted the message from this point on.
                    Files.writeString(accepted, email.messageId() + "\n", StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.SYNC);
                } catch (IOException e) {
                    throw new IllegalStateException("cannot record the accepted message", e);
                }
                if (hang) {
                    try {
                        Thread.sleep(Long.MAX_VALUE);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new EmailSendException.Temporary("interrupted", e);
                    }
                }
                return new SendResult("child-" + email.messageId());
            };
        }
    }
}
