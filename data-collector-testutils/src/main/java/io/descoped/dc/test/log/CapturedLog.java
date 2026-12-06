package io.descoped.dc.test.log;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The lines dc logs ({@code io.descoped.dc} and below) while it is open, each message formatted with the stack trace of
 * its throwable, so that a test can assert that a secret never reaches the log. It lives here, on the class path, as a
 * test of a named module does not read log4j's.
 */
public final class CapturedLog extends AbstractAppender implements AutoCloseable {

    private static final String DC = "io.descoped.dc";

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final LoggerConfig logger;

    private CapturedLog(LoggerConfig logger) {
        super("captured-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY);
        this.logger = logger;
    }

    /**
     * Starts capturing.
     *
     * @return the capture, to close when the test is done
     */
    public static CapturedLog open() {
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        LoggerConfig logger = context.getConfiguration().getLoggerConfig(DC);
        CapturedLog captured = new CapturedLog(logger);
        captured.start();
        logger.addAppender(captured, Level.ALL, null);
        context.updateLoggers();
        return captured;
    }

    @Override
    public void append(LogEvent event) {
        String line = event.getMessage().getFormattedMessage();
        if (event.getThrown() != null) {
            StringWriter trace = new StringWriter();
            event.getThrown().printStackTrace(new PrintWriter(trace));
            line = line + " " + trace;
        }
        lines.add(line);
    }

    /**
     * The lines logged so far.
     *
     * @return the lines, in order
     */
    public List<String> lines() {
        return List.copyOf(lines);
    }

    @Override
    public void close() {
        logger.removeAppender(getName());
        ((LoggerContext) LogManager.getContext(false)).updateLoggers();
        stop();
    }
}
