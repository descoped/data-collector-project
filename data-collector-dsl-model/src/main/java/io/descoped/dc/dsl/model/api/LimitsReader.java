package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.Rate;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.dsl.api.AtMost;
import io.descoped.dc.dsl.api.Budget;
import io.descoped.dc.dsl.api.BudgetLine;
import io.descoped.dc.dsl.api.CostAnswer;
import io.descoped.dc.dsl.api.LeftFrom;
import io.descoped.dc.dsl.api.RenewsFrom;
import io.descoped.dc.dsl.api.BlockedBody;
import io.descoped.dc.dsl.api.BlockedStatus;
import io.descoped.dc.dsl.api.BusyStatus;
import io.descoped.dc.dsl.api.LimitKind;
import io.descoped.dc.dsl.api.LimitLine;
import io.descoped.dc.dsl.api.StartWith;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;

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
 * out; a number out of its range is reported ({@link ModelCodes#OUT_OF_RANGE}) and read as a stand-in. The budgets
 * and the cost lines are read in the order written, each with its own block or reading, the names of headers and the
 * path of a cost as plain text. Whether the lines fit together (a start under its cap, a status not both busy and
 * blocked, a budget's window, a cost under its budgets) is for the checks of the model.
 */
public final class LimitsReader {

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
    public static Limits read(Reading reading, List<LimitLine> lines) {
        Map<String, Span> seen = new HashMap<>();
        Map<Integer, Span> busy = new LinkedHashMap<>();
        Map<Integer, Span> blocked = new LinkedHashMap<>();
        Integer atOnce = null;
        Rate rate = null;
        Integer startWith = null;
        Integer under = null;
        List<UnitBudget> budgets = new ArrayList<>();
        List<Cost> costs = new ArrayList<>();
        for (LimitLine line : lines) {
            switch (line) {
                case AtMost limit -> {
                    boolean once = limit.kind() == LimitKind.AT_ONCE;
                    if (first(reading, seen, once ? "at once" : "in a time", limit.span(), once
                            ? "a second at most n at once" : "a second at most n in a time")) {
                        int count = count(reading, limit.count(), Integer.MAX_VALUE, "the most requests of a limit");
                        if (once) {
                            atOnce = count;
                        } else {
                            rate = new Rate(count, limit.kind() == LimitKind.PER_SECOND ? ChronoUnit.SECONDS
                                    : ChronoUnit.MINUTES);
                        }
                    }
                }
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
                case Budget budget -> budgets.add(budget(reading, budget));
                case io.descoped.dc.dsl.api.Cost cost -> costs.add(cost(reading, cost));
            }
        }
        return new Limits(atOnce, rate, startWith, new ArrayList<>(busy.keySet()), new ArrayList<>(blocked.keySet()),
                under, budgets, costs);
    }

    // a budget: its units, its window and whether it is fixed, and what the source says of it
    private static UnitBudget budget(Reading reading, Budget budget) {
        int units = count(reading, budget.units(), Integer.MAX_VALUE, "the units of a budget");
        HeaderRead left = null;
        UnitBudget.Renews renews = null;
        for (BudgetLine line : budget.lines()) {
            switch (line) {
                case LeftFrom from -> left = header(reading, from.header());
                case RenewsFrom from -> renews = new UnitBudget.Renews(header(reading, from.header()),
                        switch (from.form()) {
                            case SECONDS -> UnitBudget.Renews.Form.SECONDS;
                            case EPOCH_SECONDS -> UnitBudget.Renews.Form.EPOCH_SECONDS;
                            case DATE -> UnitBudget.Renews.Form.DATE;
                        });
            }
        }
        return new UnitBudget(units, RequestLineReader.duration(reading, budget.window(), "a budget"),
                budget.fixed(), left, renews);
    }

    // a cost line: its units, what its answer does, and the requests it holds for
    private static Cost cost(Reading reading, io.descoped.dc.dsl.api.Cost cost) {
        int units = units(reading, cost.units(), "the units of a cost");
        Cost.CostReading answer = switch (cost.answer()) {
            case null -> null;
            case CostAnswer.PerItem perItem -> new Cost.PerItem(units(reading, perItem.units(),
                    "the units of an item of a cost"), QueryReader.query(reading, perItem.query(), null));
            case CostAnswer.ToldByHeader header -> new Cost.Told(new Cost.HeaderNumber(ValueReader.name(reading,
                    header.header(), "the header of a cost")));
            case CostAnswer.ToldByQuery told -> new Cost.Told(new Cost.BodyNumber(QueryReader.query(reading,
                    told.query(), null)));
        };
        String path = cost.path() == null ? null : ValueReader.plain(reading, cost.path(), "the path of a cost");
        return new Cost(units, answer, cost.method(), path);
    }

    // the header a number is read from, and the item and key of a structured one
    private static HeaderRead header(Reading reading, io.descoped.dc.dsl.api.HeaderRead read) {
        String name = ValueReader.name(reading, read.name(), "the name of a header");
        if (read.item() == null) {
            return HeaderRead.of(name);
        }
        return new HeaderRead(name, ValueReader.name(reading, read.item(), "the item of a header"),
                ValueReader.name(reading, read.key(), "the key of an item of a header"));
    }

    // a number of units, from 0; a stand-in of 0 when it is out of range, which is reported
    private static int units(Reading reading, IntegerLiteral number, String what) {
        long count = number.value();
        if (count < 0 || count > Integer.MAX_VALUE) {
            reading.report(ModelCodes.OUT_OF_RANGE, number.span(), what + ", " + Reading.shown(number.written())
                    + ", is not from 0 to " + Integer.MAX_VALUE);
            return 0;
        }
        return (int) count;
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
