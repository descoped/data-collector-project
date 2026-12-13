package io.descoped.dc.server.recovery;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * A recovery's summary gives its rate as a number, whatever the JVM's language: the rate was written with the default
 * locale and read back as a float, so a decimal comma (nb_NO, de_DE) failed every summary with a NumberFormatException
 * (server-stores-3).
 */
class RecoveryMonitorTest {

    @Test
    void thatTheSummaryIsBuiltUnderADecimalCommaLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.of("nb", "NO"));
            RecoveryMonitor monitor = new RecoveryMonitor();
            // 12 positions over 7 whole seconds
            monitor.started.set(System.currentTimeMillis() - 7_500);
            monitor.copiedPositions.set(12);

            assertEquals(1.72f, monitor.build().averageCopiedPositionsPerSecond);
        } finally {
            Locale.setDefault(before);
        }
    }
}
