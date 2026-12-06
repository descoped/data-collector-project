package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Objects;

/**
 * A feature of the language, with its name and its version: the words it owns and where each stands, the blocks and
 * the kinds of slot it defines, the functions it gives, and the codes of the diagnostics it can give. A text names the
 * features it uses on its {@code uses} line, all but the core, which every text is. The parser reads the words of the
 * core and of {@code api}; the feature of a query language or of a provider of functions describes what it gives.
 *
 * @param name      the name a text uses it by, such as {@code api} or {@code jq}
 * @param version   its version
 * @param kind      what kind of feature it is
 * @param title     its title, for people
 * @param meaning   what it is, in one or two sentences
 * @param gives     for a query language, what a query gives and with which type; {@code null} for any other kind
 * @param blocks    the blocks it defines
 * @param slots     the kinds of slot it defines
 * @param words     its words, each where it stands
 * @param reserved  the words kept for a later version, which no statement may start with yet
 * @param functions for a feature of functions, the functions it gives; empty for any other kind
 * @param codes     the codes of the diagnostics it can give
 */
public record Feature(String name, Version version, Kind kind, String title, String meaning, String gives,
                      List<Block> blocks, List<SlotKind> slots, List<Word> words, List<String> reserved,
                      List<FeatureFunction> functions, List<DiagnosticCode> codes) {

    /**
     * What kind of feature it is.
     */
    public enum Kind {
        /**
         * The core: what every text is, whatever it collects. A text never names it.
         */
        CORE("core"),
        /**
         * A domain of collecting, with words of its own, such as {@code api}.
         */
        DOMAIN("domain"),
        /**
         * A query language: its one word is its name, which a query is written with, followed by the query's text.
         */
        QUERY_LANGUAGE("query-language"),
        /**
         * Functions a deployment gives: its one word is its name, which a call is written with.
         */
        FUNCTIONS("functions");

        private final String written;

        Kind(String written) {
            this.written = written;
        }

        /**
         * The kind as a text names it.
         *
         * @return the text
         */
        public String written() {
            return written;
        }
    }

    /**
     * Creates a feature; the lists are copied.
     *
     * @param name      the name
     * @param version   the version
     * @param kind      the kind
     * @param title     the title
     * @param meaning   what it is
     * @param gives     what a query gives, or {@code null}
     * @param blocks    its blocks
     * @param slots     its kinds of slot
     * @param words     its words
     * @param reserved  its reserved words
     * @param functions its functions
     * @param codes     its codes
     */
    public Feature {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(meaning, "meaning");
        blocks = List.copyOf(blocks);
        slots = List.copyOf(slots);
        words = List.copyOf(words);
        reserved = List.copyOf(reserved);
        functions = List.copyOf(functions);
        codes = List.copyOf(codes);
    }

    /**
     * The feature of a query language. Its one word is its name, in a query, followed by the query's text in a raw
     * literal and, when the language takes bindings, by <code>with { name, ... }</code>.
     *
     * @param name          the name of the language
     * @param version       its version
     * @param title         how a message names a query of it, such as {@code jq query}
     * @param meaning       what a query of it is and what it reads, in a sentence or two
     * @param gives         what a query gives, and with which type
     * @param takesBindings whether a query of it takes bindings
     * @param codes         the codes of the diagnostics about a query of it
     * @return the feature
     */
    public static Feature queryLanguage(String name, Version version, String title, String meaning, String gives,
                                        boolean takesBindings, List<DiagnosticCode> codes) {
        List<Part> follows = takesBindings
                ? List.of(Part.slot("raw", "the text of the " + title), Part.option(Part.keyword("with"),
                        Part.sign("{"), Part.repeat(Part.slot("binding", "a value of the run the query reads as"
                                + " $name")), Part.sign("}")))
                : List.of(Part.slot("raw", "the text of the " + title));
        Word word = new Word(name, "query", "query language", 0, follows, false, true, List.of(), null, meaning,
                codes.stream().map(DiagnosticCode::code).toList());
        return new Feature(name, version, Kind.QUERY_LANGUAGE, title, meaning, Objects.requireNonNull(gives, "gives"),
                List.of(), List.of(), List.of(word), List.of(), List.of(), codes);
    }

    /**
     * The feature of a provider of functions. Its one word is its name, in a value or a placeholder, followed by
     * {@code .}, the name of a function, and the arguments in parentheses.
     *
     * @param name      the name of the provider
     * @param version   its version
     * @param meaning   what its functions are for, in a sentence
     * @param functions its functions
     * @param codes     the codes of the diagnostics about a call of it
     * @return the feature
     */
    public static Feature functions(String name, Version version, String meaning, List<FeatureFunction> functions,
                                    List<DiagnosticCode> codes) {
        List<Part> follows = List.of(Part.sign("."), Part.slot("function", "the name of a function of " + name),
                Part.sign("("), Part.option(Part.repeat(Part.slot("call-argument", "an argument"))), Part.sign(")"));
        Word word = new Word(name, "value", "functions", 0, follows, false, true, List.of(), null, meaning,
                codes.stream().map(DiagnosticCode::code).toList());
        return new Feature(name, version, Kind.FUNCTIONS, "The functions of " + name, meaning, null, List.of(),
                List.of(), List.of(word), List.of(), functions, codes);
    }

    /**
     * The feature and its version as a {@code uses} line writes them: {@code api 1}.
     *
     * @return the text
     */
    public String use() {
        return name + " " + version.written();
    }
}
