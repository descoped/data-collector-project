package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>budget units per window [fixed] [{ line... }]</code>, in a <code>limits</code> block: the units of the host
 * in a window, rolling, or fixed from midnight UTC, and what the source's answers say of it.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param units  the units of a window
 * @param window the window
 * @param fixed  whether it is written with <code>fixed</code>
 * @param lines  the lines of its block, in order; empty without one
 * @param close  the comments and blank lines before its closing <code>}</code>, or {@code null} without a block
 */
public record Budget(Span span, Trivia trivia, IntegerLiteral units, DurationLiteral window, boolean fixed,
                     List<BudgetLine> lines, Leading close) implements LimitLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param units  the units of a window
     * @param window the window
     * @param fixed  whether it is written with <code>fixed</code>
     * @param lines  the lines of its block
     * @param close  the comments before its closing <code>}</code>, or {@code null}
     */
    public Budget {
        lines = List.copyOf(lines);
    }
}
