package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * A line of a word of a connector: the word, what follows it as it was written, and the block it opens when its
 * table says it opens one.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param word   the word
 * @param pieces what follows the word, in order: the keywords and signs written and the slots filled, the commas
 *               between repeated parts among them
 * @param block  the block the line opens, or {@code null} when its word opens none
 */
public record WordLine(Span span, Trivia trivia, Name word, List<Piece> pieces, ConnectorBlock block)
        implements ConnectorLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param word   the word
     * @param pieces what follows the word, in order
     * @param block  the block the line opens, or {@code null}
     */
    public WordLine {
        pieces = List.copyOf(pieces);
    }
}
