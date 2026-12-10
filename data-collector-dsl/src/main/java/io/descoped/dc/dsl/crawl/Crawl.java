package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>crawl name url { line... }</code>: a function that crawls a web site from its URL, within its scope.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the function
 * @param url    the URL of the crawl's first entry, or {@code null} after a mistake
 * @param lines  the lines of its block, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Crawl(Span span, Trivia trivia, Name name, Value url, List<CrawlLine> lines, Leading close)
        implements Function {

    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param name   the name of the function
     * @param url    the URL of the crawl's first entry, or {@code null} after a mistake
     * @param lines  the lines of its block, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Crawl {
        lines = List.copyOf(lines);
    }
}
