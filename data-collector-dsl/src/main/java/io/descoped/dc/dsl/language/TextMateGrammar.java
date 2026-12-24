package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The TextMate grammar of the language, which editors and highlighters such as Shiki and VS Code colour a text with,
 * written from the tables of the features as {@link FeatureDocument} writes their documents, so that a word a
 * feature adds is coloured without anyone writing it down.
 *
 * <p>A TextMate grammar reads a line with patterns, not with the grammar of the language, and the words of the
 * language are contextual (a word is a keyword only where the grammar expects it, and may be a name anywhere else). So
 * it colours a word that starts a statement, at the start of a line, as a keyword, and the name a function, or the
 * specification, is declared with after it; a word that only stands inside a statement (such as {@code key} after
 * the query of {@code items}) as a keyword wherever it stands; the name of a query language before a raw literal, and
 * that literal as the query, but not a word where it is a name (before {@code =} or {@code (}, or after {@code (} or
 * {@code ,}); and the tokens of the lexer as they are: comments, strings with their escapes and
 * placeholders, raw literals, numbers, durations and signs. A name that is also a word may then now and then be
 * coloured as the word; nothing in the text changes for it.
 */
public final class TextMateGrammar {

    /** The name of the grammar's file, in the directory of the language's documents. */
    public static final String FILE_NAME = "dc.tmLanguage.json";

    /** The name of the language, as a code block of Markdown names it ({@code ```dc}), and its file extension. */
    public static final String LANGUAGE = "dc";

    /** The other name a code block may give the language ({@code ```dcl}). */
    public static final String ALIAS = "dcl";

    private static final String SCOPE = "source." + LANGUAGE;
    private static final String NAME = "[A-Za-z_][A-Za-z0-9_-]*";
    private static final String BEFORE = "(?<![A-Za-z0-9_-])";
    private static final String AFTER = "(?![A-Za-z0-9_-])";
    private static final String END_OF_RAW = "'(?!')|$";
    private static final Pattern WORD = Pattern.compile(NAME);

    private TextMateGrammar() {
    }

    /**
     * The grammar of a language of these features.
     *
     * @param features the features, as the language has them
     * @return the grammar as JSON, ending with a line feed
     */
    public static String json(List<Feature> features) {
        Set<String> statements = new LinkedHashSet<>();
        Set<String> declarations = new LinkedHashSet<>();
        Set<String> inner = new LinkedHashSet<>();
        Set<String> queryLanguages = new LinkedHashSet<>();
        Set<String> featureNames = new LinkedHashSet<>();
        for (Feature feature : features) {
            if (feature.kind() == Feature.Kind.CONNECTOR) {
                // a connector's words are coloured as names: the grammar colours the built-in features' words
                continue;
            }
            if (feature.kind() != Feature.Kind.CORE) {
                featureNames.add(feature.name());
            }
            if (feature.kind() == Feature.Kind.QUERY_LANGUAGE) {
                queryLanguages.add(feature.name());
            }
            List<Word> words = new ArrayList<>(feature.words());
            feature.takes().forEach(taken -> words.add(taken.word()));
            for (Word word : words) {
                if (word.in().equals(Language.QUERY)) {
                    if (!queryLanguages.contains(word.word())) {
                        inner.add(word.word());
                    }
                } else if (!word.in().equals(CoreFeature.VALUE)) {
                    statements.add(word.word());
                    if (word.group().equals("function")) {
                        declarations.add(word.word());
                    }
                }
                keywords(word.follows(), inner);
            }
        }
        inner.removeAll(queryLanguages);

        Map<String, Object> repository = new LinkedHashMap<>();
        repository.put("comment", match("//.*$", "comment.line.double-slash.dc"));
        repository.put("specification", captures("^\\s*(specification)\\s+(" + NAME + ")",
                "keyword.control.dc", "entity.name.type.dc"));
        repository.put("uses", uses());
        repository.put("declaration", captures("^\\s*" + words(declarations) + "\\s+(" + NAME + ")",
                "keyword.control.dc", "entity.name.function.dc"));
        repository.put("statement", captures("^\\s*" + words(statements) + AFTER, "keyword.control.dc"));
        repository.put("string", string());
        repository.put("query", raw(BEFORE + words(queryLanguages) + "\\s*(')", "support.function.query.dc",
                "meta.query.dc", "string.regexp.query.dc"));
        repository.put("named", raw(BEFORE + "(setting|secret)\\s*(')", "storage.type.dc", "meta.named.dc",
                "string.quoted.single.dc"));
        repository.put("raw", raw("(')", null, "string.quoted.single.dc", null));
        repository.put("provided", captures(BEFORE + "(" + NAME + ")(\\.)(" + NAME + ")(?=\\()",
                "entity.name.namespace.dc", "punctuation.accessor.dc", "entity.name.function.dc"));
        repository.put("call", captures(BEFORE + "(" + NAME + ")(?=\\()", "entity.name.function.dc"));
        // a word inside a statement, but not where it is a name: an argument's, before = or (, or after ( or ,
        repository.put("keyword", match(BEFORE + "(?<![(,])(?<![(,] )" + words(inner) + AFTER + "(?!\\s*[=(])",
                "keyword.other.dc"));
        repository.put("constant", match(BEFORE + "(true|false)" + AFTER, "constant.language.boolean.dc"));
        repository.put("duration", captures(BEFORE + "(-?[0-9]+)(ms|s|m|h)" + AFTER, "constant.numeric.dc",
                "keyword.other.unit.dc"));
        repository.put("number", match(BEFORE + "-?[0-9]+(?:\\.[0-9]+)?" + AFTER, "constant.numeric.dc"));
        // a name is taken whole, so that a - in it is no sign; it keeps the colour of the text
        repository.put("name", Map.of("match", BEFORE + NAME));
        repository.put("operator", match("\\.\\.|[!<>]=?|=|\\+|-|\\|", "keyword.operator.dc"));
        repository.put("punctuation", match("[{}()]", "punctuation.section.dc"));
        repository.put("separator", match(",|\\.", "punctuation.separator.dc"));

        Map<String, Object> grammar = new LinkedHashMap<>();
        grammar.put("$schema", "https://raw.githubusercontent.com/martinring/tmlanguage/master/tmlanguage.json");
        grammar.put("name", LANGUAGE);
        grammar.put("displayName", "Data Collector Language (DCL)");
        grammar.put("aliases", List.of(ALIAS));
        grammar.put("scopeName", SCOPE);
        grammar.put("fileTypes", List.of(LANGUAGE));
        grammar.put("patterns", includes("comment", "specification", "uses", "declaration", "statement",
                "expression"));
        repository.put("expression", Map.of("patterns", includes("comment", "string", "query", "named", "raw",
                "provided", "call", "keyword", "constant", "duration", "number", "name", "operator", "punctuation",
                "separator")));
        grammar.put("repository", repository);
        return Json.write(grammar);
    }

    /**
     * The name of the file of a feature's own grammar, which a plug-in ships: the feature's name,
     * {@code css.tmLanguage.json}.
     *
     * @param feature the feature
     * @return the name of the file
     */
    public static String fileName(Feature feature) {
        return feature.name() + ".tmLanguage.json";
    }

    /**
     * The scope name of a feature's own grammar: {@code dc.injection.css}.
     *
     * @param feature the feature
     * @return the scope name
     */
    public static String scopeName(Feature feature) {
        return LANGUAGE + ".injection." + feature.name();
    }

    /**
     * The grammar of one feature that a plug-in gives, which an editor or a highlighter adds beside the language's own
     * ({@link #FILE_NAME}, the grammar of dc's features): an injection grammar into {@code source.dc}, which colours
     * what the feature adds as the language's grammar colours dc's own. A query language's name before a raw literal,
     * and that literal as the query; a word of a connector that starts a statement, at the start of a line, and the
     * name a function is declared with after it; a word that only stands inside a statement wherever it stands, but
     * not where it is a name; and a fetcher's options before their {@code =}. A word of another feature that the
     * feature's blocks take is its owner's, and coloured by its owner's grammar. The grammar names the scope it goes
     * into twice: as its {@code injectionSelector}, which editors read, and in {@code injectTo}, which Shiki reads.
     *
     * @param feature the feature, as the language has it
     * @return the grammar as JSON, ending with a line feed
     */
    public static String injection(Feature feature) {
        Set<String> statements = new LinkedHashSet<>();
        Set<String> declarations = new LinkedHashSet<>();
        Set<String> inner = new LinkedHashSet<>();
        // a connector's words are its own; every other kind has one word, its name, which the language's grammar
        // colours where it stands (a call, a provided function, a signer) or this one does (a query)
        if (feature.kind() == Feature.Kind.CONNECTOR) {
            for (Word word : feature.words()) {
                if (word.in().equals(Language.QUERY)) {
                    inner.add(word.word());
                } else if (!word.in().equals(CoreFeature.VALUE)) {
                    statements.add(word.word());
                    if (word.group().equals("function")) {
                        declarations.add(word.word());
                    }
                }
                keywords(word.follows(), inner);
            }
        }
        Set<String> options = new LinkedHashSet<>();
        feature.options().forEach(option -> options.add(option.name()));
        String scope = "." + LANGUAGE + "." + feature.name();

        Map<String, Object> repository = new LinkedHashMap<>();
        List<Object> patterns = new ArrayList<>();
        if (!declarations.isEmpty()) {
            repository.put("declaration", captures("^\\s*" + words(declarations) + "\\s+(" + NAME + ")",
                    "keyword.control" + scope, "entity.name.function" + scope));
            patterns.add(Map.of("include", "#declaration"));
        }
        if (!statements.isEmpty()) {
            repository.put("statement", captures("^\\s*" + words(statements) + AFTER, "keyword.control" + scope));
            patterns.add(Map.of("include", "#statement"));
        }
        if (feature.kind() == Feature.Kind.QUERY_LANGUAGE) {
            repository.put("query", raw(BEFORE + words(Set.of(feature.name())) + "\\s*(')",
                    "support.function.query" + scope, "meta.query" + scope, "string.regexp.query" + scope));
            patterns.add(Map.of("include", "#query"));
        }
        if (!inner.isEmpty()) {
            repository.put("keyword", match(BEFORE + "(?<![(,])(?<![(,] )" + words(inner) + AFTER + "(?!\\s*[=(])",
                    "keyword.other" + scope));
            patterns.add(Map.of("include", "#keyword"));
        }
        if (!options.isEmpty()) {
            repository.put("option", match(BEFORE + words(options) + "(?=\\s*=)", "variable.parameter" + scope));
            patterns.add(Map.of("include", "#option"));
        }

        Map<String, Object> grammar = new LinkedHashMap<>();
        grammar.put("$schema", "https://raw.githubusercontent.com/martinring/tmlanguage/master/tmlanguage.json");
        grammar.put("name", LANGUAGE + "-" + feature.name());
        grammar.put("scopeName", scopeName(feature));
        grammar.put("injectionSelector", "L:" + SCOPE + " -comment -string -meta.query -meta.named");
        grammar.put("injectTo", List.of(SCOPE));
        grammar.put("patterns", patterns);
        grammar.put("repository", repository);
        return Json.write(grammar);
    }

    // the words written as they are in what follows a word, at any depth
    private static void keywords(List<Part> parts, Set<String> into) {
        for (Part part : parts) {
            switch (part) {
                case Part.Keyword keyword -> into.add(keyword.word());
                case Part.Option option -> keywords(option.parts(), into);
                case Part.Choice choice -> choice.choices().forEach(group -> keywords(group, into));
                case Part.Repeat repeat -> keywords(repeat.parts(), into);
                case Part.Sign _, Part.Slot _, Part.Opens _ -> {
                }
            }
        }
    }

    // one group of the words, the longest first, so that no word is taken for the start of a longer one; a word is a
    // name, of letters, digits, _ and -, so it needs no quoting in a pattern
    private static String words(Set<String> words) {
        if (words.isEmpty()) {
            return "(?!)";
        }
        List<String> sorted = new ArrayList<>(words);
        for (String word : sorted) {
            if (!WORD.matcher(word).matches()) {
                throw new IllegalArgumentException("the keyword " + word + " is not a name");
            }
        }
        sorted.sort(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
        return "(" + String.join("|", sorted) + ")";
    }

    // the uses line: the names of the features and their versions
    private static Map<String, Object> uses() {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("begin", "^\\s*(uses)" + AFTER);
        rule.put("beginCaptures", Map.of("1", Map.of("name", "keyword.control.dc")));
        rule.put("end", "$");
        rule.put("patterns", List.of(
                Map.of("include", "#comment"),
                match(BEFORE + NAME, "support.type.feature.dc"),
                match("[0-9]+(?:\\.[0-9]+)?", "constant.numeric.dc"),
                match(",", "punctuation.separator.dc")));
        return rule;
    }

    // a string: its escapes, and its placeholders, which hold a name or a call; it ends at its line's end
    private static Map<String, Object> string() {
        Map<String, Object> placeholder = new LinkedHashMap<>();
        placeholder.put("begin", "\\$\\{");
        placeholder.put("beginCaptures", Map.of("0", Map.of("name", "punctuation.section.embedded.begin.dc")));
        placeholder.put("end", "\\}|$");
        placeholder.put("endCaptures", Map.of("0", Map.of("name", "punctuation.section.embedded.end.dc")));
        placeholder.put("name", "meta.embedded.placeholder.dc");
        placeholder.put("patterns", List.of(
                Map.of("include", "#named"),
                Map.of("include", "#raw"),
                Map.of("include", "#provided"),
                Map.of("include", "#constant"),
                Map.of("include", "#number"),
                match(BEFORE + NAME, "variable.other.dc"),
                match("[(),.]", "punctuation.separator.dc")));
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("begin", "\"");
        rule.put("beginCaptures", Map.of("0", Map.of("name", "punctuation.definition.string.begin.dc")));
        rule.put("end", "\"|$");
        rule.put("endCaptures", Map.of("0", Map.of("name", "punctuation.definition.string.end.dc")));
        rule.put("name", "string.quoted.double.dc");
        rule.put("patterns", List.of(
                match("\\\\[\"\\\\$nrt]", "constant.character.escape.dc"),
                match("\\\\.", "invalid.illegal.escape.dc"),
                placeholder));
        return rule;
    }

    // a raw literal, where '' is a ', after what begin matches: the name of a query language, of setting or secret,
    // or nothing; it ends at its line's end
    private static Map<String, Object> raw(String begin, String word, String name, String content) {
        Map<String, Object> captures = new LinkedHashMap<>();
        if (word != null) {
            captures.put("1", Map.of("name", word));
        }
        captures.put(word != null ? "2" : "1", Map.of("name", "punctuation.definition.string.begin.dc"));
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("begin", begin);
        rule.put("beginCaptures", captures);
        rule.put("end", END_OF_RAW);
        rule.put("endCaptures", Map.of("0", Map.of("name", "punctuation.definition.string.end.dc")));
        rule.put("name", name);
        if (content != null) {
            rule.put("contentName", content);
        }
        rule.put("patterns", List.of(match("''", "constant.character.escape.dc")));
        return rule;
    }

    private static Map<String, Object> match(String pattern, String name) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("match", pattern);
        rule.put("name", name);
        return rule;
    }

    // a match whose groups have these names, in order
    private static Map<String, Object> captures(String pattern, String... names) {
        Map<String, Object> captures = new LinkedHashMap<>();
        for (int i = 0; i < names.length; i++) {
            captures.put(String.valueOf(i + 1), Map.of("name", names[i]));
        }
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("match", pattern);
        rule.put("captures", captures);
        return rule;
    }

    private static List<Object> includes(String... names) {
        List<Object> includes = new ArrayList<>();
        for (String name : names) {
            includes.add(Map.of("include", "#" + name));
        }
        return includes;
    }
}
