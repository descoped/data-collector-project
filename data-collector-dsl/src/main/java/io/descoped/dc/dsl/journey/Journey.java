package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>journey name [url] { line... }</code>: a function that opens a browser session at its URL, or at the issuer's
 * authorization endpoint when it has none, runs its steps in the browser, then the steps of {@code api} on the page.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the function
 * @param url    the URL the session opens first, or {@code null} when it has none, or after a mistake
 * @param lines  its fetcher and its steps in the browser, in order
 * @param steps  the steps that run on the page after them, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Journey(Span span, Trivia trivia, Name name, Value url, List<JourneyLine> lines, List<Step> steps,
                      Leading close) implements Function {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param name   the name of the function
     * @param url    the URL the session opens first, or {@code null} when it has none, or after a mistake
     * @param lines  its fetcher and its steps in the browser, in order
     * @param steps  the steps that run on the page after them, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Journey {
        lines = List.copyOf(lines);
        steps = List.copyOf(steps);
    }
}
