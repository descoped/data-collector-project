package io.descoped.dc.api.grammar;

import java.util.List;
import java.util.Objects;

/**
 * A block of a connector, the lines between a <code>{</code> and its <code>}</code>. The first block of a connector
 * is the block of its function and is named as the connector; every other is named {@code <connector>-<name>}.
 *
 * @param name       the name of the block
 * @param noun       what the block is, for a message: {@code the shelf}
 * @param meaning    what its lines say, in one sentence
 * @param sections   the sections of its lines, in order, for people: a word's {@link Word#order()} is an index here
 * @param atLeastOne the group of words the block has one line of at least, or {@code null}
 */
public record Block(String name, String noun, String meaning, List<String> sections, String atLeastOne) {

    /**
     * Creates the block, with an unmodifiable copy of its sections.
     *
     * @param name       the name
     * @param noun       the noun
     * @param meaning    the meaning
     * @param sections   the sections, one at least
     * @param atLeastOne the group, or {@code null}
     * @throws NullPointerException     if a part but the group is {@code null}
     * @throws IllegalArgumentException if it has no section
     */
    public Block {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(noun, "noun");
        Objects.requireNonNull(meaning, "meaning");
        sections = List.copyOf(sections);
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("the block " + name + " has no section");
        }
    }
}
