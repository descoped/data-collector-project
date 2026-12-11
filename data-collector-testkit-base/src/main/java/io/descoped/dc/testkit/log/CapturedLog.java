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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * The lines dc logs ({@code io.descoped.dc} and below) while it is open, each message formatted with the stack trace of
 * its throwable, so that a test can assert that a secret never reaches the log.
 * <p>
 * {@link #open(String...)} also captures every line of the loggers it names, at every level, whatever the log
 * configuration of the test says: the contracts of the plug-ins open it with the package of the plug-in, so that a line
 * a plug-in logs at {@code DEBUG} is read as well. It reads what is logged through each of the three ways a plug-in
 * logs: SLF4J and Log4j 2 (SLF4J reaches Log4j 2 in a test with the kit), {@code java.util.logging}, and
 * {@link System.Logger}, which logs through {@code java.util.logging} unless the test installs a logger finder of its
 * own. A logger of another library is read only when it is named. Those lines are captured only, not written by the
 * test's own appenders or handlers. A logger the configuration names is set to every level while the capture is open,
 * and back to its own level when it is closed.
 */
public final class CapturedLog implements AutoCloseable {

    private static final String DC = "io.descoped.dc";

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Log4j log4j;
    private final Jul jul;

    private CapturedLog(Set<String> loggers) {
        this.log4j = new Log4j(loggers, lines::add);
        this.jul = new Jul(loggers, lines::add);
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
        Set<String> names = new LinkedHashSet<>();
        names.add(DC);
        names.addAll(List.of(loggers));
        return new CapturedLog(names);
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
        try {
            log4j.close();
        } finally {
            jul.close();
        }
    }

    // a line as the capture keeps it: the message and the stack trace of its throwable
    private static String line(String message, Throwable thrown) {
        if (thrown == null) {
            return message;
        }
        StringWriter trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        return message + " " + trace;
    }

    // the capture of Log4j 2, which SLF4J reaches: an appender of its own on the loggers
    private static final class Log4j {

        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final Appender appender;
        // the configurations of loggers the capture was added to, the levels of those it set to every level, and the
        // names of those it made
        private final List<LoggerConfig> joined = new ArrayList<>();
        private final Map<LoggerConfig, Level> levels = new LinkedHashMap<>();
        private final List<String> made = new ArrayList<>();

        Log4j(Set<String> loggers, Consumer<String> lines) {
            appender = new Appender(lines);
            appender.start();
            Configuration configuration = context.getConfiguration();
            boolean first = true;
            for (String name : loggers) {
                LoggerConfig existing = configuration.getLoggerConfig(name);
                if (first) {
                    // dc's own loggers: what the configuration says of them, every line it lets through
                    existing.addAppender(appender, Level.ALL, null);
                    joined.add(existing);
                    first = false;
                    continue;
                }
                if (made.contains(name)) {
                    continue;
                }
                if (existing.getName().equals(name)) {
                    // a logger the configuration names: joined, and at every level until the capture is closed
                    if (!joined.contains(existing)) {
                        existing.addAppender(appender, Level.ALL, null);
                        joined.add(existing);
                    }
                    if (!levels.containsKey(existing)) {
                        levels.put(existing, existing.getLevel());
                        existing.setLevel(Level.ALL);
                    }
                } else {
                    // a logger of its own at every level, which writes to this capture alone
                    LoggerConfig own = new LoggerConfig(name, Level.ALL, false);
                    own.addAppender(appender, Level.ALL, null);
                    configuration.addLogger(name, own);
                    made.add(name);
                }
            }
            context.updateLoggers();
        }

        void close() {
            joined.forEach(logger -> logger.removeAppender(appender.getName()));
            levels.forEach(LoggerConfig::setLevel);
            made.forEach(context.getConfiguration()::removeLogger);
            context.updateLoggers();
            appender.stop();
        }
    }

    private static final class Appender extends AbstractAppender {

        private final Consumer<String> lines;

        Appender(Consumer<String> lines) {
            super("captured-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY);
            this.lines = lines;
        }

        @Override
        public void append(LogEvent event) {
            lines.accept(line(event.getMessage().getFormattedMessage(), event.getThrown()));
        }
    }

    // the capture of java.util.logging, and of System.Logger, which logs through it: a handler on the loggers, each
    // named one at every level while the capture is open; a logger below another the capture holds is not given the
    // handler again
    private static final class Jul {

        // held, since java.util.logging keeps its loggers weakly and would forget a level set on one
        private final Map<Logger, java.util.logging.Level> loggers = new LinkedHashMap<>();
        private final Handler handler;

        Jul(Set<String> names, Consumer<String> lines) {
            Formatter formatter = new SimpleFormatter();
            handler = new Handler() {
                @Override
                public void publish(LogRecord logRecord) {
                    lines.accept(line(formatter.formatMessage(logRecord), logRecord.getThrown()));
                }

                @Override
                public void flush() {
                    // nothing is buffered
                }

                @Override
                public void close() {
                    // nothing is held
                }
            };
            handler.setLevel(java.util.logging.Level.ALL);
            for (String name : names) {
                if (names.stream().anyMatch(other -> !other.equals(name) && name.startsWith(other + "."))) {
                    continue;
                }
                Logger logger = Logger.getLogger(name);
                loggers.put(logger, logger.getLevel());
                if (!name.equals(DC)) {
                    // dc's own loggers keep what the configuration says of them, as in Log4j 2
                    logger.setLevel(java.util.logging.Level.ALL);
                }
                logger.addHandler(handler);
            }
        }

        void close() {
            loggers.forEach((logger, level) -> {
                logger.removeHandler(handler);
                logger.setLevel(level);
            });
        }
    }
}
