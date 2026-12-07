package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>keep kind, ...</code>: the kinds of document a crawl stores.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param kinds  the kinds, in order
 */
public record Keep(Span span, Trivia trivia, List<Name> kinds) implements CrawlLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param kinds  the kinds, in order
     */
    public Keep {
        kinds = List.copyOf(kinds);
    }
}
