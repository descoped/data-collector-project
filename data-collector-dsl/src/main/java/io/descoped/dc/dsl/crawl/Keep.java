package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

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
