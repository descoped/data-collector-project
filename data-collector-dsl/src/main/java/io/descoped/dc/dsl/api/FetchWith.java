package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>fetch with fetcher(name = value, ...)</code>: the fetcher a request, a feed or the HTML pages of a crawl fetch
 * through, in place of {@code http}, with its options.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param fetcher the name of the fetcher
 * @param options the options, in order
 */
public record FetchWith(Span span, Trivia trivia, Name fetcher, List<FetchOption> options) implements RequestLine,
        CrawlLine, JourneyLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span    where it is in the text
     * @param trivia  the comments and blank lines around it
     * @param fetcher the name of the fetcher
     * @param options the options, in order
     */
    public FetchWith {
        options = List.copyOf(options);
    }
}
