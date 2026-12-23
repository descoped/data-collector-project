package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Objects;

/**
 * A word of a feature where it stands: the block it starts a line of (or the place of a query or a value it stands
 * in), what follows it in order, whether the block must have it, may have it more than once, or may not have it with
 * another word, its default, what it means, and the codes of the diagnostics about it. The parser reads these.
 *
 * @param word       the word
 * @param in         the block it starts a line of ({@link Block#name()}), or {@code query} for a term of a query, or
 *                   {@code value} for the name of a function provider
 * @param group      the group of words it belongs to in the block, for people: {@code header}, {@code function},
 *                   {@code request line}, {@code step}, ...
 * @param order      its place among the sections of its block ({@link Block#sections()}): a line of a later section
 *                   stands after every line of an earlier one
 * @param follows    what follows it, in order
 * @param required   whether its block must have it
 * @param repeats    whether its block may have it more than once
 * @param excludes   the words its block may not have together with it
 * @param byDefault  what holds when the block does not have it, or {@code null}
 * @param meaning    what it means, in one sentence
 * @param codes      the codes of the diagnostics about it, besides those of every statement
 * @param since      the minor version of its feature the word came in, 0 for the first: a text whose {@code uses}
 *                   line names an earlier minor of the feature does not use it ({@code spec.later-word})
 */
public record Word(String word, String in, String group, int order, List<Part> follows, boolean required,
                   boolean repeats, List<String> excludes, String byDefault, String meaning, List<String> codes,
                   int since) {

    /**
     * Creates a word; the lists are copied.
     *
     * @param word      the word
     * @param in        the block
     * @param group     the group
     * @param order     its section
     * @param follows   what follows it
     * @param required  whether its block must have it
     * @param repeats   whether its block may have it more than once
     * @param excludes  the words it excludes
     * @param byDefault its default, or {@code null}
     * @param meaning   its meaning
     * @param codes     its codes
     * @param since     the minor it came in, 0 or more
     * @throws IllegalArgumentException if the minor is below 0
     */
    public Word {
        Objects.requireNonNull(word, "word");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(group, "group");
        follows = List.copyOf(follows);
        excludes = List.copyOf(excludes);
        Objects.requireNonNull(meaning, "meaning");
        codes = List.copyOf(codes);
        if (since < 0) {
            throw new IllegalArgumentException("a keyword is introduced in a minor of 0 or more: " + word + " since "
                    + since);
        }
    }
}
