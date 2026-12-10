package io.descoped.dc.dsl.language;

import java.util.List;

/**
 * Builds a {@link Word} of a table: by default a word may repeat, is not required, excludes nothing and has no
 * default.
 */
public final class WordBuilder {

    private final String word;
    private final String in;
    private final String group;
    private final int order;
    private List<Part> follows = List.of();
    private boolean required;
    private boolean repeats = true;
    private List<String> excludes = List.of();
    private String byDefault;
    private String meaning;
    private List<String> codes = List.of();
    private int since;

    private WordBuilder(String word, String in, String group, int order) {
        this.word = word;
        this.in = in;
        this.group = group;
        this.order = order;
    }

    /**
     * Starts a word.
     *
     * @param word  the word
     * @param in    the block it stands in, or {@code query} or {@code value}
     * @param group the group it belongs to in its block
     * @param order the section of the block's lines it stands in
     * @return the builder
     */
    public static WordBuilder word(String word, String in, String group, int order) {
        return new WordBuilder(word, in, group, order);
    }

    /**
     * What follows the word on its line.
     *
     * @param parts the parts
     * @return this builder
     */
    public WordBuilder follows(Part... parts) {
        this.follows = List.of(parts);
        return this;
    }

    /**
     * The block must have the word.
     *
     * @return this builder
     */
    public WordBuilder required() {
        this.required = true;
        return this;
    }

    /**
     * The word stands at most once in its block.
     *
     * @return this builder
     */
    public WordBuilder once() {
        this.repeats = false;
        return this;
    }

    /**
     * The words that cannot stand in the block with this one.
     *
     * @param words the words
     * @return this builder
     */
    public WordBuilder excludes(String... words) {
        this.excludes = List.of(words);
        return this;
    }

    /**
     * What a missing word stands for.
     *
     * @param text the default, in words
     * @return this builder
     */
    public WordBuilder byDefault(String text) {
        this.byDefault = text;
        return this;
    }

    /**
     * What the word means, in one sentence.
     *
     * @param text the meaning
     * @return this builder
     */
    public WordBuilder means(String text) {
        this.meaning = text;
        return this;
    }

    /**
     * The codes of the diagnostics the word gives.
     *
     * @param list the codes
     * @return this builder
     */
    public WordBuilder codes(String... list) {
        this.codes = List.of(list);
        return this;
    }

    /**
     * The minor version of its feature the word comes in; without it, the first, 0.
     *
     * @param minor the minor
     * @return this builder
     */
    public WordBuilder since(int minor) {
        this.since = minor;
        return this;
    }

    /**
     * The word.
     *
     * @return the word
     */
    public Word build() {
        return new Word(word, in, group, order, follows, required, repeats, excludes, byDefault, meaning, codes,
                since);
    }
}
