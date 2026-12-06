package io.descoped.dc.dsl.language;

import java.util.List;

/**
 * Builds a {@link Word} of a table: by default a word may repeat, is not required, excludes nothing and has no
 * default.
 */
final class WordBuilder {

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

    private WordBuilder(String word, String in, String group, int order) {
        this.word = word;
        this.in = in;
        this.group = group;
        this.order = order;
    }

    static WordBuilder word(String word, String in, String group, int order) {
        return new WordBuilder(word, in, group, order);
    }

    WordBuilder follows(Part... parts) {
        this.follows = List.of(parts);
        return this;
    }

    WordBuilder required() {
        this.required = true;
        return this;
    }

    WordBuilder once() {
        this.repeats = false;
        return this;
    }

    WordBuilder excludes(String... words) {
        this.excludes = List.of(words);
        return this;
    }

    WordBuilder byDefault(String text) {
        this.byDefault = text;
        return this;
    }

    WordBuilder means(String text) {
        this.meaning = text;
        return this;
    }

    WordBuilder codes(String... list) {
        this.codes = List.of(list);
        return this;
    }

    Word build() {
        return new Word(word, in, group, order, follows, required, repeats, excludes, byDefault, meaning, codes);
    }
}
