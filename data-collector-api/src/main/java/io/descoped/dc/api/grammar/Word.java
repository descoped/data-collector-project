package io.descoped.dc.api.grammar;

import java.util.List;
import java.util.Objects;

/**
 * A word of a connector, which starts a line of one of its blocks.
 *
 * @param word      the word: an ASCII letter or {@code _}, then ASCII letters, digits, {@code _} and {@code -}
 * @param in        the block it starts a line of
 * @param group     its group, for people and for {@link Block#atLeastOne()}
 * @param order     the section of the block it stands in, an index of {@link Block#sections()}: a line of an earlier
 *                  section stands before a line of a later one
 * @param follows   the parts after it, in order
 * @param required  whether its block must have it
 * @param repeats   whether it may stand more than once in its block
 * @param excludes  the words of its block that may not stand beside it
 * @param byDefault what holds when its block does not have it, for people, or {@code null}
 * @param meaning   what it says, in one sentence
 * @param codes     the codes of the diagnostics about it: the connector's own, or dc's {@code syntax.*},
 *                  {@code spec.*} and {@code connector.*}
 * @param since     the minor version of the connector it came in, 0 for the first
 */
public record Word(String word, String in, String group, int order, List<Part> follows, boolean required,
                   boolean repeats, List<String> excludes, String byDefault, String meaning, List<String> codes,
                   int since) {

    /**
     * Creates the word, with unmodifiable copies of its lists.
     *
     * @param word      the word
     * @param in        the block
     * @param group     the group
     * @param order     the section
     * @param follows   the parts
     * @param required  whether it is required
     * @param repeats   whether it repeats
     * @param excludes  the words it excludes
     * @param byDefault the default, or {@code null}
     * @param meaning   the meaning
     * @param codes     the codes
     * @param since     the minor it came in
     * @throws NullPointerException     if a part but the default is {@code null}
     * @throws IllegalArgumentException if the section or the minor is below 0
     */
    public Word {
        Objects.requireNonNull(word, "word");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(group, "group");
        follows = List.copyOf(follows);
        excludes = List.copyOf(excludes);
        Objects.requireNonNull(meaning, "meaning");
        codes = List.copyOf(codes);
        if (order < 0 || since < 0) {
            throw new IllegalArgumentException("the order or the since of the keyword " + word + " is below 0");
        }
    }

    /**
     * A word that may repeat, is not required, excludes nothing, has no default and no codes, and came in the first
     * version: the most words of a connector are such, and the methods {@code with...} and {@link #once()} give the
     * others.
     *
     * @param word    the word
     * @param in      the block
     * @param group   the group
     * @param order   the section
     * @param meaning the meaning
     * @param follows the parts
     * @return the word
     */
    public static Word of(String word, String in, String group, int order, String meaning, Part... follows) {
        return new Word(word, in, group, order, List.of(follows), false, true, List.of(), null, meaning, List.of(),
                0);
    }

    /**
     * This word, standing once in its block.
     *
     * @return the word
     */
    public Word once() {
        return new Word(word, in, group, order, follows, required, false, excludes, byDefault, meaning, codes, since);
    }

    /**
     * This word, required in its block.
     *
     * @return the word
     */
    public Word withRequired() {
        return new Word(word, in, group, order, follows, true, repeats, excludes, byDefault, meaning, codes, since);
    }

    /**
     * This word, with a default.
     *
     * @param value what holds when its block does not have it
     * @return the word
     */
    public Word withDefault(String value) {
        return new Word(word, in, group, order, follows, required, repeats, excludes, value, meaning, codes, since);
    }

    /**
     * This word, with the codes of the diagnostics about it.
     *
     * @param codes the codes
     * @return the word
     */
    public Word withCodes(String... codes) {
        return new Word(word, in, group, order, follows, required, repeats, excludes, byDefault, meaning,
                List.of(codes), since);
    }

    /**
     * This word, excluding words of its block.
     *
     * @param words the words it excludes
     * @return the word
     */
    public Word withExcludes(String... words) {
        return new Word(word, in, group, order, follows, required, repeats, List.of(words), byDefault, meaning, codes,
                since);
    }

    /**
     * This word, of a later minor version of the connector.
     *
     * @param minor the minor it came in
     * @return the word
     */
    public Word withSince(int minor) {
        return new Word(word, in, group, order, follows, required, repeats, excludes, byDefault, meaning, codes,
                minor);
    }
}
