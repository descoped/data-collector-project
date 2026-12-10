package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>limits { line... }</code> or <code>limits for origin { line... }</code>, in the block of the source: what the
 * host of the source's URL, or the host of the origin, allows and how it speaks.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param forOrigin whether it is written with <code>for</code> and an origin
 * @param origin    the origin, or {@code null} without <code>for</code> or after a mistake
 * @param lines     the lines of its block, in order
 * @param close     the comments and blank lines before its closing <code>}</code>
 */
public record Limits(Span span, Trivia trivia, boolean forOrigin, Value origin, List<LimitLine> lines, Leading close)
        implements SourceLine {
    /**
     * Creates the node; the list is copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param forOrigin whether it is written with <code>for</code> and an origin
     * @param origin    the origin, or {@code null}
     * @param lines     the lines of its block, in order
     * @param close     the comments and blank lines before its closing <code>}</code>
     */
    public Limits {
        lines = List.copyOf(lines);
    }
}
