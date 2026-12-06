package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Objects;

/**
 * A block of the language: the lines between a <code>{</code> and its <code>}</code>. Every line of a block starts with
 * a word of the block ({@link Word#in()}), but in a block that has an {@code entry}: its lines are entries, a name and
 * what follows it.
 *
 * @param name       the name of the block, such as {@code feed}
 * @param noun       how a message names it, such as {@code the feed}
 * @param meaning    what it is, in one sentence
 * @param sections   the sections of its lines, in the order they stand, such as {@code the request lines} and
 *                   {@code the steps}; a word's {@link Word#order()} is the index of its section
 * @param atLeastOne the group of words of which the block has at least one, or {@code null}
 * @param entry      what a line of the block is when its lines are entries, not words; empty otherwise
 */
public record Block(String name, String noun, String meaning, List<String> sections, String atLeastOne,
                    List<Part> entry) {

    /**
     * Creates a block; the lists are copied.
     *
     * @param name       the name
     * @param noun       how a message names it
     * @param meaning    what it is
     * @param sections   its sections, in order
     * @param atLeastOne the group it has one of at least, or {@code null}
     * @param entry      what an entry is, or empty
     */
    public Block {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(noun, "noun");
        Objects.requireNonNull(meaning, "meaning");
        sections = List.copyOf(sections);
        entry = List.copyOf(entry);
    }
}
