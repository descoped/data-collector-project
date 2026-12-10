package io.descoped.dc.testkit.log;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The lines dc logs ({@code io.descoped.dc} and below) while it is open, each message formatted with the stack trace of
 * its throwable, so that a test can assert that a secret never reaches the log. It lives here, on the class path, as a
 * test of a named module does not read log4j's.
 * <p>
 * {@link #open(String...)} also captures every line of the loggers it names, at every level, whatever the log
 * configuration of the test says: the contracts of the plug-ins open it with the package of the plug-in, so that a line
 * a plug-in logs at {@code DEBUG} is read as well. Those lines are captured only, not written by the test's own
 * appenders. A logger the configuration names is set to every level while the capture is open, and back to its own
 * level when it is closed.
 */
public final class CapturedLog extends AbstractAppender implements AutoCloseable {

    private static final String DC = "io.descoped.dc";

    private final List<String> lines = new CopyOnWriteArrayList<>();
    // the configurations of loggers the capture was added to, the levels of those it set to every level, and the names
    // of those it made
    private final List<LoggerConfig> joined = new ArrayList<>();
    private final Map<LoggerConfig, Level> levels = new LinkedHashMap<>();
    private final List<String> made = new ArrayList<>();

    private CapturedLog() {
        super("captured-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY);
    }

    /**
     * Starts capturing what dc logs.
     *
     * @return the capture, to close when the test is done
     */
    public static CapturedLog open() {
        return open(new String[0]);
    }

    /**
     * Starts capturing what dc logs, and every line of the named loggers and those below them, at every level.
     *
     * @param loggers the names of the loggers, such as a plug-in's package
     * @return the capture, to close when the test is done
     */
    public static CapturedLog open(String... loggers) {
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = context.getConfiguration();
        CapturedLog captured = new CapturedLog();
        captured.start();
        LoggerConfig dc = configuration.getLoggerConfig(DC);
        dc.addAppender(captured, Level.ALL, null);
        captured.joined.add(dc);
        for (String name : loggers) {
            LoggerConfig existing = configuration.getLoggerConfig(name);
            if (captured.made.contains(name)) {
                continue;
            }
            if (existing.getName().equals(name)) {
                // a logger the configuration names: joined, and at every level until the capture is closed
                if (!captured.joined.contains(existing)) {
                    existing.addAppender(captured, Level.ALL, null);
                    captured.joined.add(existing);
                }
                if (!captured.levels.containsKey(existing)) {
                    captured.levels.put(existing, existing.getLevel());
                    existing.setLevel(Level.ALL);
                }
            } else {
                // a logger of its own at every level, which writes to this capture alone
                LoggerConfig own = new LoggerConfig(name, Level.ALL, false);
                own.addAppender(captured, Level.ALL, null);
                configuration.addLogger(name, own);
                captured.made.add(name);
            }
        }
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
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        joined.forEach(logger -> logger.removeAppender(getName()));
        levels.forEach(LoggerConfig::setLevel);
        made.forEach(context.getConfiguration()::removeLogger);
        context.updateLoggers();
        stop();
    }
}
