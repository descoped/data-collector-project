package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>process "name" yields a, b</code>, the <code>yields</code> optional: run a processor.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param processor the name of the processor
 * @param yields    the variables it gives, in order
 */
public record Process(Span span, Trivia trivia, StringLiteral processor, List<Name> yields) implements Step {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param processor the name of the processor
     * @param yields    the variables it gives, in order
     */
    public Process {
        yields = List.copyOf(yields);
    }
}
