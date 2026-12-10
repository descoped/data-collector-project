package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A feature of the language, with its name and its version: the words it owns and where each stands, the blocks and
 * the kinds of slot it defines, the functions or the signers it gives or the options its fetcher takes, and the codes
 * of the diagnostics it can give. A text names the features it uses on its {@code uses} line, all but the core, which
 * every text is. The parser reads the words of the core, of {@code api}, of {@code crawl}, of {@code journey} and of
 * {@code auth} by their grammars, and the words of a connector by its tables; the feature of a query language, of a
 * provider of functions, of a provider of signers or of a fetcher describes what it gives.
 * <p>
 * A feature may build on another ({@code auth} builds on {@code api}): it may add lines to the blocks of the feature it
 * builds on, and its own blocks may take named words of that feature ({@link #takes()}), which keep their owner. A
 * text that uses such a word names the feature that owns it.
 * {@link FeatureDocument} writes a feature as the JSON document tools read.
 *
 * @param name      the name a text uses it by, such as {@code api} or {@code jq}
 * @param version   its version
 * @param kind      what kind of feature it is
 * @param title     its title, for people
 * @param meaning   what it is, in one or two sentences
 * @param buildsOn  the names of the features it builds on, whose blocks it may add lines to and whose words its blocks
 *                  may take; empty for most
 * @param queries   for a query language, what its queries read and give; {@code null} for any other kind
 * @param blocks    the blocks it defines
 * @param slots     the kinds of slot it defines
 * @param words     its words, each where it stands
 * @param takes     the words of the features it builds on that stand in its own blocks, each where it stands there,
 *                  with the feature that owns it
 * @param reserved  the words kept for a later version, which no statement may start with yet
 * @param functions for a feature of functions, the functions it gives; empty for any other kind
 * @param signers   for a feature of signers, the signers it gives; empty for any other kind
 * @param options   for a fetcher, the options it takes; empty for any other kind
 * @param codes     the codes of the diagnostics it can give
 */
public record Feature(String name, Version version, Kind kind, String title, String meaning, List<String> buildsOn,
                      Queries queries, List<Block> blocks, List<SlotKind> slots, List<Word> words, List<Taken> takes,
                      List<String> reserved,
                      List<FeatureFunction> functions, List<FeatureSigner> signers, List<FeatureOption> options,
                      List<DiagnosticCode> codes) {

    // the section of the specification's lines its functions stand in
    private static final int FUNCTIONS = 2;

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
        FUNCTIONS("functions"),
        /**
         * Signers of requests a deployment gives: its one word is its name, which a signer is written with after
         * {@code signed by}.
         */
        SIGNERS("signers"),
        /**
         * A fetcher a deployment gives: its one word is its name, which a request fetches through after
         * {@code fetch with}, followed by its options in parentheses.
         */
        FETCHER("fetcher"),
        /**
         * A connector a deployment gives, which reads one product's API: its name is the word of its function,
         * {@code name id { ... }}, and its other words stand only in its own blocks, read by their tables. It builds
         * on {@code api}.
         */
        CONNECTOR("connector");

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
     * A word of a feature this one builds on that stands in a block of this one: the feature that owns it, and the
     * word where it stands here. Its meaning is its owner's.
     *
     * @param owner the name of the feature that owns the word
     * @param word  the word where it stands
     */
    public record Taken(String owner, Word word) {

        /**
         * Creates the taken word.
         *
         * @param owner the owner
         * @param word  the word
         */
        public Taken {
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(word, "word");
        }
    }

    /**
     * What the queries of a query language read and give.
     *
     * @param gives         what a query gives, and with which type, as a split and as a value, in a sentence or two
     * @param readsInput    whether a query reads the text of the query before it in a pipeline, which it must have,
     *                      and not the document at hand
     * @param takesBindings whether a query takes bindings, <code>with { name }</code>, which it reads as
     *                      {@code $name}
     * @param splits        whether a query of the language can be the split of {@code items} or {@code each}
     */
    public record Queries(String gives, boolean readsInput, boolean takesBindings, boolean splits) {

        /**
         * Creates the description.
         *
         * @param gives         what a query gives
         * @param readsInput    whether a query reads its input
         * @param takesBindings whether a query takes bindings
         * @param splits        whether a query can split
         */
        public Queries {
            Objects.requireNonNull(gives, "gives");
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
     * @param buildsOn  the features it builds on
     * @param queries   what its queries read and give, or {@code null}
     * @param blocks    its blocks
     * @param slots     its kinds of slot
     * @param words     its words
     * @param takes     the words of other features its blocks take
     * @param reserved  its reserved words
     * @param functions its functions
     * @param signers   its signers
     * @param options   its options
     * @param codes     its codes
     * @throws IllegalArgumentException if a query language does not say what its queries read and give, or a feature
     *                                  of another kind does
     */
    public Feature {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(meaning, "meaning");
        if ((kind == Kind.QUERY_LANGUAGE) != (queries != null)) {
            throw new IllegalArgumentException("a query language, and only a query language, says what its queries"
                    + " read and give: " + name);
        }
        buildsOn = List.copyOf(buildsOn);
        blocks = List.copyOf(blocks);
        slots = List.copyOf(slots);
        words = List.copyOf(words);
        takes = List.copyOf(takes);
        reserved = List.copyOf(reserved);
        functions = List.copyOf(functions);
        signers = List.copyOf(signers);
        options = List.copyOf(options);
        codes = List.copyOf(codes);
    }

    /**
     * The feature of a query language. Its one word is its name, in a query, followed by the query's text in a raw
     * literal and, when the language takes bindings, by <code>with { name, ... }</code>.
     *
     * @param name    the name of the language
     * @param version its version
     * @param title   how a message names a query of it, such as {@code jq query}
     * @param meaning what a query of it is and what it reads, in a sentence or two
     * @param queries what its queries read and give
     * @param codes   the codes of the diagnostics about a query of it
     * @return the feature
     */
    public static Feature queryLanguage(String name, Version version, String title, String meaning, Queries queries,
                                        List<DiagnosticCode> codes) {
        List<Part> follows = queries.takesBindings()
                ? List.of(Part.slot("raw", "the text of the " + title), Part.option(Part.keyword("with"),
                        Part.sign("{"), Part.repeat(Part.slot("binding", "a value of the run the query reads as"
                                + " $name")), Part.sign("}")))
                : List.of(Part.slot("raw", "the text of the " + title));
        Word word = new Word(name, "query", "query language", 0, follows, false, true, List.of(), null, meaning,
                codes.stream().map(DiagnosticCode::code).toList(), 0);
        return new Feature(name, version, Kind.QUERY_LANGUAGE, title, meaning, List.of(), queries, List.of(),
                List.of(), List.of(word), List.of(), List.of(), List.of(), List.of(), List.of(), codes);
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
                codes.stream().map(DiagnosticCode::code).toList(), 0);
        return new Feature(name, version, Kind.FUNCTIONS, "The functions of " + name, meaning, List.of(), null,
                List.of(), List.of(), List.of(word), List.of(), List.of(), functions, List.of(), List.of(), codes);
    }

    /**
     * The feature of a provider of signers. Its one word is its name, after {@code signed by}, followed by {@code .},
     * the name of a signer, and the arguments by their names in parentheses.
     *
     * @param name    the name of the provider
     * @param version its version
     * @param meaning what its signers are for, in a sentence
     * @param signers its signers
     * @param codes   the codes of the diagnostics about a signer of it
     * @return the feature
     */
    public static Feature signers(String name, Version version, String meaning, List<FeatureSigner> signers,
                                  List<DiagnosticCode> codes) {
        List<Part> follows = List.of(Part.sign("."), Part.slot(Language.SIGNER, "the name of a signer of " + name),
                Part.sign("("), Part.option(Part.repeat(Part.slot("signer-argument", "an argument by its name"))),
                Part.sign(")"));
        Word word = new Word(name, Language.SIGNER, "signers", 0, follows, false, true, List.of(), null, meaning,
                codes.stream().map(DiagnosticCode::code).toList(), 0);
        return new Feature(name, version, Kind.SIGNERS, "The signers of " + name, meaning, List.of(), null,
                List.of(), List.of(), List.of(word), List.of(), List.of(), List.of(), signers, List.of(), codes);
    }

    /**
     * The feature of a fetcher. Its one word is its name, after {@code fetch with}, followed by its options by their
     * names in parentheses.
     *
     * @param name    the name of the fetcher
     * @param version its version
     * @param meaning what it fetches, in a sentence
     * @param options its options
     * @param codes   the codes of the diagnostics about a fetch with it
     * @return the feature
     */
    public static Feature fetcher(String name, Version version, String meaning, List<FeatureOption> options,
                                  List<DiagnosticCode> codes) {
        List<Part> follows = List.of(Part.sign("("), Part.option(Part.repeat(Part.slot("fetch-option",
                "an option by its name"))), Part.sign(")"));
        Word word = new Word(name, Language.FETCHER, "fetchers", 0, follows, false, true, List.of(), null, meaning,
                codes.stream().map(DiagnosticCode::code).toList(), 0);
        return new Feature(name, version, Kind.FETCHER, "The fetcher " + name, meaning, List.of(), null,
                List.of(), List.of(), List.of(word), List.of(), List.of(), List.of(), List.of(), options, codes);
    }

    /**
     * The feature of a connector. Its function word is its name, which dc makes and puts first among its words: it
     * stands in the specification as a function, followed by the function's id and the connector's first block,
     * {@code name id { ... }}. Its other words stand in its own blocks; they are its own, and no other feature's word
     * stands there but the ones it takes. The language holds a connector to the rules of its tables ({@link Language}).
     *
     * @param name     the name of the connector, which is the word of its function
     * @param version  its version
     * @param title    its title, for people
     * @param meaning  what it reads, in a sentence or two
     * @param buildsOn the features it builds on: {@code api}, and {@code auth} when it takes its login line
     * @param blocks   its blocks: the first is the block of its function and is named as the connector, every other
     *                 is named {@code <name>-<block>}
     * @param words    its words, each in one of its blocks
     * @param takes    the words of other features its blocks take: the {@code auth} line in its function's block
     * @param codes    the codes of the diagnostics it gives, each {@code <name>.<words>}
     * @return the feature
     */
    public static Feature connector(String name, Version version, String title, String meaning,
                                    List<String> buildsOn, List<Block> blocks, List<Word> words, List<Taken> takes,
                                    List<DiagnosticCode> codes) {
        Word function = new Word(name, CoreFeature.SPECIFICATION, CoreFeature.FUNCTION_GROUP, FUNCTIONS,
                List.of(Part.slot("name", "the id of the function"), Part.opens(name)), false, true, List.of(), null,
                meaning, List.of(), 0);
        List<Word> all = new ArrayList<>();
        all.add(function);
        all.addAll(words);
        return new Feature(name, version, Kind.CONNECTOR, title, meaning, buildsOn, null, blocks, List.of(), all,
                takes, List.of(), List.of(), List.of(), List.of(), codes);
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
