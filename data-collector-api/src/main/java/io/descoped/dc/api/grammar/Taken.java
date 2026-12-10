package io.descoped.dc.api.grammar;

import java.util.Objects;

/**
 * A word of dc's a connector's block takes, and where it stands.
 *
 * @param word  the word
 * @param in    the block it stands in: the block of the connector's function
 * @param order the section of the block it stands in
 */
public record Taken(TakenWord word, String in, int order) {

    /**
     * Creates the taken word.
     *
     * @param word  the word
     * @param in    the block
     * @param order the section
     * @throws NullPointerException     if the word or the block is {@code null}
     * @throws IllegalArgumentException if the section is below 0
     */
    public Taken {
        Objects.requireNonNull(word, "word");
        Objects.requireNonNull(in, "in");
        if (order < 0) {
            throw new IllegalArgumentException("order is below 0");
        }
    }
}
