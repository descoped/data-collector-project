package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.Leading;

import java.util.List;

/**
 * The block a line of a connector opens: its lines, and the comments before its <code>}</code>.
 *
 * @param lines the lines, in order
 * @param close the comments and blank lines before its closing <code>}</code>
 */
public record ConnectorBlock(List<ConnectorLine> lines, Leading close) {

    /**
     * Creates the block; the list is copied.
     *
     * @param lines the lines, in order
     * @param close the comments and blank lines before its closing <code>}</code>
     */
    public ConnectorBlock {
        lines = List.copyOf(lines);
    }
}
