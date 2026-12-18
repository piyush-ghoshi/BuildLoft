package app.buildloft.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/** Captures log events (message plus the throwable text) so tests can assert on what is written. */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private LogCapture(Logger logger) {
        this.logger = logger;
        appender.start();
        logger.addAppender(appender);
    }

    /** Captures everything logged at DEBUG or above under the given logger name ("" captures the root). */
    public static LogCapture of(String loggerName) {
        Logger logger = (Logger) LoggerFactory.getLogger(loggerName.isEmpty() ? Logger.ROOT_LOGGER_NAME : loggerName);
        return new LogCapture(logger);
    }

    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    /** All captured output as one string: formatted message plus any exception message. */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent e : events()) {
            sb.append(e.getLevel()).append(' ').append(e.getFormattedMessage()).append('\n');
            if (e.getThrowableProxy() != null) {
                sb.append(e.getThrowableProxy().getClassName()).append(": ")
                        .append(e.getThrowableProxy().getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    public boolean has(Level level, String fragment) {
        return events().stream().anyMatch(e -> e.getLevel() == level && e.getFormattedMessage().contains(fragment));
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        appender.stop();
    }
}