package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Limits;
import io.descoped.dc.api.model.Rate;
import io.descoped.dc.dsl.syntax.AtMost;
import io.descoped.dc.dsl.syntax.BlockedBody;
import io.descoped.dc.dsl.syntax.BlockedStatus;
import io.descoped.dc.dsl.syntax.BusyStatus;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.LimitKind;
import io.descoped.dc.dsl.syntax.LimitLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StartWith;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The lines of a <code>limits</code> block of the source: each kind of <code>at most</code> once (at once, and in a
 * second or a minute), <code>start with</code> once (the parser refuses a second), each status once in
 * <code>busy when status</code> and once in <code>blocked when status</code>, and <code>blocked when body under</code>
 * once. A second line that says what one before it says is reported ({@link ModelCodes#DUPLICATE_LIMIT}) and left
 * out; a number out of its range is reported ({@link ModelCodes#OUT_OF_RANGE}) and read as a stand-in. Whether the
 * lines fit together (a start under its cap, a status not both busy and blocked) is for the checks of the model.
 */
final class LimitsReader {

    private static final int LEAST_STATUS = 100;
    private static final int MOST_STATUS = 599;
    // a status code that stands in for one out of range
    private static final int STAND_IN_STATUS = 599;

    private LimitsReader() {
    }

    /**
     * Reads the lines of a block.
     *
     * @param reading the reading
     * @param lines   the lines
     * @return the limits
     */
    static Limits read(Reading reading, List<LimitLine> lines) {
        Block block = new Block(reading);
        lines.forEach(block::read);
        return block.limits();
    }

    // what the lines of one block say, as they are read
    private static final class Block {

        private final Reading reading;
        private final Map<String, Span> seen = new HashMap<>();
        private final Map<Integer, Span> busy = new LinkedHashMap<>();
        private final Map<Integer, Span> blocked = new LinkedHashMap<>();
        private Integer atOnce;
        private Rate rate;
        private Integer startWith;
        private Integer under;

        Block(Reading reading) {
            this.reading = reading;
        }

        void read(LimitLine line) {
            switch (line) {
                case AtMost limit -> atMost(limit);
                case StartWith start -> {
                    if (reading.once(seen, "start", start.span())) {
                        startWith = count(reading, start.count(), Integer.MAX_VALUE, "the start of a limit");
                    }
                }
                case BusyStatus status -> status(reading, busy, status.status(), status.span(), "busy when status");
                case BlockedStatus status -> status(reading, blocked, status.status(), status.span(),
                        "blocked when status");
                case BlockedBody body -> {
                    if (first(reading, seen, "body", body.span(), "a second blocked when body under")) {
                        under = count(reading, body.kilobytes(), Limits.MOST_KILOBYTES, "the size in KB of blocked"
                                + " when body under");
                    }
                }
            }
        }

        // at most n at once, or n per second or minute, each once in a block
        private void atMost(AtMost limit) {
            boolean once = limit.kind() == LimitKind.AT_ONCE;
            if (!first(reading, seen, once ? "at once" : "in a time", limit.span(), once
                    ? "a second at most n at once" : "a second at most n in a time")) {
                return;
            }
            int count = count(reading, limit.count(), Integer.MAX_VALUE, "the most requests of a limit");
            if (once) {
                atOnce = count;
            } else {
                rate = new Rate(count, limit.kind() == LimitKind.PER_SECOND ? ChronoUnit.SECONDS
                        : ChronoUnit.MINUTES);
            }
        }

        Limits limits() {
            return new Limits(atOnce, rate, startWith, new ArrayList<>(busy.keySet()),
                    new ArrayList<>(blocked.keySet()), under);
        }
    }

    // whether a line is the first of its kind in the block; a second is reported
    private static boolean first(Reading reading, Map<String, Span> seen, String kind, Span span, String what) {
        Span before = seen.putIfAbsent(kind, span);
        if (before == null) {
            return true;
        }
        reading.report(ModelCodes.DUPLICATE_LIMIT, span, what + " in one block of limits; the first is at "
                + before.line() + ":" + before.column());
        return false;
    }

    // a status of busy when or blocked when, once in its kind
    private static void status(Reading reading, Map<Integer, Span> statuses, IntegerLiteral code, Span span,
                               String what) {
        long value = code.value();
        if (value < LEAST_STATUS || value > MOST_STATUS) {
            reading.report(ModelCodes.OUT_OF_RANGE, code.span(), "the status code " + Reading.shown(code.written())
                    + " of " + what + " is not from " + LEAST_STATUS + " to " + MOST_STATUS);
            statuses.putIfAbsent(STAND_IN_STATUS, span);
            return;
        }
        Span before = statuses.putIfAbsent((int) value, span);
        if (before != null) {
            reading.report(ModelCodes.DUPLICATE_LIMIT, span, "the status " + value + " a second time in " + what
                    + " of one block of limits; the first is at " + before.line() + ":" + before.column());
        }
    }

    // a number of the block, from 1 to the most; a stand-in of 1 when it is out of range, which is reported
    private static int count(Reading reading, IntegerLiteral number, int most, String what) {
        long count = number.value();
        if (count < 1 || count > most) {
            reading.report(ModelCodes.OUT_OF_RANGE, number.span(), what + ", " + Reading.shown(number.written())
                    + ", is not from 1 to " + most);
            return 1;
        }
        return (int) count;
    }
}
