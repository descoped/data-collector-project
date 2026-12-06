package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>uses api 1, jq 1</code>: the features the text uses, each with its version; the first line of the
 * specification.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param features the features, in the order written
 */
public record Uses(Span span, Trivia trivia, List<FeatureUse> features) implements Statement {

    /**
     * Creates the node; the list is copied.
     *
     * @param span     where it is in the text
     * @param trivia   the comments and blank lines around it
     * @param features the features
     */
    public Uses {
        features = List.copyOf(features);
    }
}
