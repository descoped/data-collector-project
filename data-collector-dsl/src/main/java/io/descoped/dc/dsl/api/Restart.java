package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>restart when status n, ...</code>: the statuses with which the source refuses where a pass of a feed starts
 * from what an earlier pass left, so that a new pass starts over.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param statuses the statuses, in the order written
 */
public record Restart(Span span, Trivia trivia, List<IntegerLiteral> statuses) implements FeedLine, JourneyLine {

    /**
     * Creates the line.
     *
     * @param span     where it is in the text
     * @param trivia   the comments and blank lines around it
     * @param statuses the statuses
     */
    public Restart {
        statuses = List.copyOf(statuses);
    }
}
