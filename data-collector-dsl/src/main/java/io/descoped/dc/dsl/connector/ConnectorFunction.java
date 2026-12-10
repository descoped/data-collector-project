package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>connector name { line... }</code>: the function of a connector, its name the connector's.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param feature the word that starts it, the name of the connector
 * @param name    the name of the function, or {@code null} after a mistake
 * @param lines   the lines of its block, in order
 * @param close   the comments and blank lines before its closing <code>}</code>
 */
public record ConnectorFunction(Span span, Trivia trivia, Name feature, Name name, List<ConnectorLine> lines,
                                Leading close) implements Function {

    /**
     * Creates the node; the list is copied.
     *
     * @param span    where it is in the text
     * @param trivia  the comments and blank lines around it
     * @param feature the word that starts it
     * @param name    the name of the function, or {@code null} after a mistake
     * @param lines   the lines of its block, in order
     * @param close   the comments and blank lines before its closing <code>}</code>
     */
    public ConnectorFunction {
        lines = List.copyOf(lines);
    }
}
