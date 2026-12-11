package io.descoped.dc.testkit.log;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The capture reads what a plug-in logs, at every level, through each way a plug-in logs: SLF4J (to Log4j 2 in a test
 * with the kit), java.util.logging and System.Logger; it reads nothing once closed, and a logger it does not name is
 * not read.
 */
class CapturedLogTest {

    static final String PLUGIN = "org.example.plugin";

    @Test
    void itReadsEachWayAPlugInLogsAtEveryLevel() {
        List<String> lines;
        try (CapturedLog log = CapturedLog.open(PLUGIN)) {
            LoggerFactory.getLogger(PLUGIN + ".Slf4j").debug("through slf4j");
            Logger.getLogger(PLUGIN + ".Jul").fine("through java.util.logging");
            System.getLogger(PLUGIN + ".SystemLogger").log(System.Logger.Level.DEBUG, "through System.Logger");
            Logger.getLogger("org.example.other").severe("not named");
            lines = log.lines();
        }
        assertTrue(lines.contains("through slf4j"), lines::toString);
        assertTrue(lines.contains("through java.util.logging"), lines::toString);
        assertTrue(lines.contains("through System.Logger"), lines::toString);
        assertTrue(lines.stream().noneMatch(line -> line.contains("not named")), lines::toString);
    }

    @Test
    void itReadsAThrowablesTraceAndNothingOnceClosed() {
        CapturedLog log = CapturedLog.open(PLUGIN);
        Logger.getLogger(PLUGIN).log(Level.WARNING, "failed", new IllegalStateException("the cause"));
        log.close();
        Logger.getLogger(PLUGIN).warning("after");
        LoggerFactory.getLogger(PLUGIN).warn("after");

        assertEquals(1, log.lines().size(), log.lines()::toString);
        assertTrue(log.lines().getFirst().startsWith("failed"), log.lines()::toString);
        assertTrue(log.lines().getFirst().contains("IllegalStateException: the cause"), log.lines()::toString);
    }
}
