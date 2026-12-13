package io.descoped.dc.server.integrity;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A check's summary gives the time it ran and its rate over that time: from its start to its end once it ended, so
 * reading it later gives the same, and to now while it runs. A check that had ended read 190.9 positions a second 20 s
 * after its start and 0.0 after a restart (real-source test plan, A6).
 */
class IntegrityCheckJobSummaryTest {

    static IntegrityCheckJobSummary.Summary summary(boolean running, long started, long ended, long checked) {
        return new IntegrityCheckJobSummary.Summary("topic", running, false, started, ended, "1", "100", "100", checked, 0, 0,
                null, null);
    }

    @Test
    void thatAnEndedCheckIsMeasuredToItsEnd() {
        IntegrityCheckJobSummary.Summary summary = summary(false, 1_000, 3_500, 100);

        assertEquals("CLOSED", summary.status);
        assertEquals("0 days, 0 hours, 0 minutes, 2 seconds, 500 millis", summary.since);
        assertEquals(40.0f, summary.averageCheckedPositionsPerSecond);
    }

    // server-stores-3: the rate was written in the JVM's language and read back as a float, so a decimal comma
    // (nb_NO, de_DE) failed every summary with a NumberFormatException
    @Test
    void thatTheSummaryIsBuiltUnderADecimalCommaLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.of("nb", "NO"));

            assertEquals(1714.29f, summary(false, 1_000, 1_007, 12).averageCheckedPositionsPerSecond);
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void thatACheckShorterThanASecondHasItsRate() {
        IntegrityCheckJobSummary.Summary summary = summary(false, 1_000, 1_008, 5);

        assertEquals("0 days, 0 hours, 0 minutes, 0 seconds, 8 millis", summary.since);
        assertEquals(625.0f, summary.averageCheckedPositionsPerSecond);
    }

    @Test
    void thatARunningCheckIsMeasuredToNow() {
        long started = System.currentTimeMillis() - 10_000;
        IntegrityCheckJobSummary.Summary summary = summary(true, started, 0, 1_000);

        assertEquals("RUNNING", summary.status);
        assertTrue(summary.since.startsWith("0 days, 0 hours, 0 minutes, 1"), summary.since);
        assertTrue(summary.averageCheckedPositionsPerSecond > 90 && summary.averageCheckedPositionsPerSecond <= 100,
                () -> "rate " + summary.averageCheckedPositionsPerSecond);
    }
}
