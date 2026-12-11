package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.Comparison;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.JourneyStep;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>wait for query comparison query every duration up to duration</code>: what the answer of a request of a
 * journey is waited for, the request sent again every while until the comparison holds, at most the longest wait.
 *
 * @param span       where it is in the text
 * @param trivia     the comments and blank lines around it
 * @param left       the left value
 * @param comparison how the two compare
 * @param right      the right value
 * @param every      the wait before the request is sent again
 * @param upTo       the longest wait
 */
public record AnswerWait(Span span, Trivia trivia, Query left, Comparison comparison, Query right,
                         DurationLiteral every, DurationLiteral upTo) implements JourneyStep {
}
