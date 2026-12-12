package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.core.limits.BudgetHeaders;
import io.descoped.dc.core.limits.RunLimits;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What an answer says of its host's budgets, read the one way for dc's own requests and for those a fetcher makes of
 * its own: the units its cost line adds to the attempt's cost, and the source's word on each budget the text
 * declares.
 */
final class BudgetReading {

    private BudgetReading() {
    }

    /**
     * Whether a cost line reads the body of an answer: its items, or a number in it.
     *
     * @param line the line, or {@code null}
     * @return {@code true} when it does
     */
    static boolean readsBody(Cost line) {
        return line != null && (line.reading() instanceof Cost.PerItem
                || line.reading() instanceof Cost.Told told && told.read() instanceof Cost.BodyNumber);
    }

    /**
     * The units an answer adds to the cost of its attempt: so many for each item, or the whole number it gives, less
     * the cost spent before it was sent.
     *
     * @param line     the cost line, which reads the answer
     * @param headers  the answer's headers
     * @param document the answer's document, read when the line reads the body
     * @param queries  the queries of the run
     * @return the units, below zero for units given back
     */
    static long added(Cost line, Map<String, List<String>> headers, Supplier<Doc> document, QueryRunner queries) {
        return switch (line.reading()) {
            case Cost.PerItem(var units, var split) -> (long) units * queries.items(split, document.get(),
                    Map.of()).size();
            case Cost.Told(Cost.HeaderNumber(var header)) -> {
                Long told = BudgetHeaders.number(headers, HeaderRead.of(header));
                yield told == null ? 0 : told - line.units();
            }
            case Cost.Told(Cost.BodyNumber(var query)) -> {
                Doc read = document.get();
                Object told = queries.value(query, read, read, Map.of());
                long units = switch (told) {
                    case Number number -> number.longValue();
                    case String text -> Long.parseLong(text.strip());
                    case null, default -> line.units();
                };
                yield units < 0 ? 0 : units - line.units();
            }
        };
    }

    /**
     * What the headers of an answer say of each budget of its host: the units it has left, and when it renews.
     *
     * @param pass    the pass of the attempt
     * @param headers the answer's headers
     * @return the words, one for each budget the answer speaks of
     */
    static List<RunLimits.BudgetWord> words(RunLimits.Pass pass, Map<String, List<String>> headers) {
        Instant now = pass.now();
        List<RunLimits.BudgetWord> words = new ArrayList<>();
        for (UnitBudget budget : pass.budgets()) {
            Long left = budget.left() == null ? null : BudgetHeaders.number(headers, budget.left());
            Instant renews = budget.renews() == null ? null : BudgetHeaders.renews(headers, budget.renews(), now);
            if (left != null || renews != null) {
                words.add(new RunLimits.BudgetWord(budget, left, renews));
            }
        }
        return words;
    }
}
