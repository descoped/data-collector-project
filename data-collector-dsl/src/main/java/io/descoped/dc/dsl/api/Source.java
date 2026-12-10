package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>source url { line... }</code>, the block optional: where the source is and how to reach it. A URL of a
 * request that starts with <code>/</code> is relative to the source's URL; the lines of its block are the headers of
 * every request, its signer, the client certificate and the blocks of limits of the hosts a run reaches.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param url    the URL of the source, or {@code null} after a mistake
 * @param lines  the lines of its block, in order; empty without a block
 * @param close  the comments and blank lines before its closing <code>}</code>, or {@code null} when it has no block
 */
public record Source(Span span, Trivia trivia, Value url, List<SourceLine> lines, Leading close) implements Header {
    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param url    the URL of the source, or {@code null} after a mistake
     * @param lines  the lines of its block, in order; empty without a block
     * @param close  the comments and blank lines before its closing <code>}</code>, or {@code null} when it has no
     *               block
     */
    public Source {
        lines = List.copyOf(lines);
    }
}
