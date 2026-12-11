package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * The tables of a feature in Markdown, for its document in {@code docs/language}: they are written from the same
 * tables as its JSON document ({@link FeatureDocument}), and stand in the document between the lines
 * {@code <!-- generated NAME -->} and {@code <!-- end generated NAME -->}, which {@link #SECTIONS} names.
 */
public final class FeatureTables {

    /**
     * The tables a document may hold: {@code about} (the feature, its version and kind, its uses line, the features it
     * builds on and its JSON document), {@code blocks}, {@code slots}, {@code words}, {@code takes} (the words of
     * features it builds on that its blocks take), {@code reserved}, {@code queries} (a query language only),
     * {@code options} (a fetcher only) and {@code codes}.
     */
    public static final List<String> SECTIONS = List.of("about", "blocks", "slots", "words", "takes", "reserved",
            "queries", "options", "codes");

    private FeatureTables() {
    }

    /**
     * The line that starts a table in a document.
     *
     * @param section  the name of the table, one of {@link #SECTIONS}
     * @return the line, without its line feed
     */
    public static String start(String section) {
        return "<!-- generated " + section + " -->";
    }

    /**
     * The line that ends a table in a document.
     *
     * @param section  the name of the table, one of {@link #SECTIONS}
     * @return the line, without its line feed
     */
    public static String end(String section) {
        return "<!-- end generated " + section + " -->";
    }

    /**
     * A table of a feature.
     *
     * @param section  the name of the table, one of {@link #SECTIONS}
     * @param feature  the feature
     * @param language the language the feature is read in: it says where the blocks its words stand in are
     * @return the table in Markdown, each line ending with a line feed
     * @throws IllegalArgumentException if the name is not one of {@link #SECTIONS}, the feature has nothing for it, or
     *                                  a text the table writes as code (a name, a word and what follows it, a
     *                                  default) holds a backtick, which would end the code
     */
    public static String section(String section, Feature feature, Language language) {
        return switch (section) {
            case "about" -> about(feature);
            case "blocks" -> blocks(feature);
            case "slots" -> slots(feature);
            case "words" -> words(feature, language);
            case "takes" -> takes(feature, language);
            case "reserved" -> reserved(feature);
            case "queries" -> queries(feature);
            case "options" -> options(feature);
            case "codes" -> codes(feature);
            default -> throw new IllegalArgumentException("no table is named " + section + ": the tables are "
                    + SECTIONS);
        };
    }

    /**
     * The tables a feature's document holds, in the order of {@link #SECTIONS}: {@code about}, {@code words} and
     * {@code codes} always, and each other one the feature has something for.
     *
     * @param feature the feature
     * @return the names of the tables
     */
    public static List<String> sections(Feature feature) {
        List<String> sections = new ArrayList<>(List.of("about"));
        if (!feature.blocks().isEmpty()) {
            sections.add("blocks");
        }
        if (!feature.slots().isEmpty()) {
            sections.add("slots");
        }
        sections.add("words");
        if (!feature.takes().isEmpty()) {
            sections.add("takes");
        }
        if (!feature.reserved().isEmpty()) {
            sections.add("reserved");
        }
        if (feature.queries() != null) {
            sections.add("queries");
        }
        if (!feature.options().isEmpty()) {
            sections.add("options");
        }
        sections.add("codes");
        return List.copyOf(sections);
    }

    /**
     * A feature's document with each of its tables written anew from the feature, between its {@link #start} and
     * {@link #end} lines; the text around them is kept as it is.
     *
     * @param document the document, as it is
     * @param feature  the feature
     * @param language the language the feature is read in
     * @return the document with its tables as the feature gives them
     * @throws IllegalArgumentException if a table the feature has ({@link #sections}) does not stand in the document,
     *                                  or one it has nothing for does
     */
    public static String fill(String document, Feature feature, Language language) {
        String text = document;
        List<String> sections = sections(feature);
        for (String section : sections) {
            String start = start(section) + "\n";
            String end = end(section);
            int from = text.indexOf(start);
            int to = from < 0 ? -1 : text.indexOf(end, from);
            if (from < 0 || to < from) {
                throw new IllegalArgumentException("the document has no table " + section + " between the lines "
                        + start.strip() + " and " + end);
            }
            text = text.substring(0, from + start.length()) + section(section, feature, language) + text.substring(to);
        }
        for (String section : SECTIONS) {
            if (!sections.contains(section) && text.contains(start(section))) {
                throw new IllegalArgumentException("the document has a table " + section + ", which "
                        + feature.use() + " has nothing for");
            }
        }
        return text;
    }

    /**
     * A new document of a feature, for a plug-in that has none yet: its front matter (a {@code title}, the feature
     * and its version, and a {@code description}, its meaning), which a site of documents reads, a title, and each of
     * its tables in its place, to write the reference around.
     *
     * @param feature  the feature
     * @param language the language the feature is read in
     * @return the document, ending with a line feed
     */
    public static String skeleton(Feature feature, Language language) {
        StringBuilder out = new StringBuilder(frontMatter(feature)).append("\n# ").append(feature.use()).append(": ")
                .append(feature.title()).append("\n");
        for (String section : sections(feature)) {
            out.append('\n').append(start(section)).append('\n').append(section(section, feature, language))
                    .append(end(section)).append('\n');
        }
        return out.toString();
    }

    private static String frontMatter(Feature feature) {
        StringBuilder out = new StringBuilder("---\ntitle: \"").append(feature.use()).append("\"\ndescription: >-\n");
        StringBuilder line = new StringBuilder();
        for (String word : feature.meaning().strip().split("\\s+")) {
            if (!line.isEmpty() && line.length() + 1 + word.length() > 116) {
                out.append("  ").append(line).append('\n');
                line.setLength(0);
            }
            line.append(line.isEmpty() ? "" : " ").append(word);
        }
        return out.append("  ").append(line).append("\n---\n").toString();
    }

    private static String about(Feature feature) {
        StringBuilder out = new StringBuilder("| | |\n|---|---|\n");
        row(out, "Feature", code(feature.name()));
        row(out, "Version", feature.version().written());
        row(out, "Kind", feature.kind().written());
        row(out, "Uses line", feature.kind() == Feature.Kind.CORE ? "never named: every text is the core"
                : code("uses " + feature.use()));
        if (!feature.buildsOn().isEmpty()) {
            StringJoiner bases = new StringJoiner(", ");
            feature.buildsOn().forEach(base -> bases.add(code(base)));
            row(out, "Builds on", bases.toString());
        }
        row(out, "JSON document", "[`" + FeatureDocument.fileName(feature) + "`](" + FeatureDocument.fileName(feature)
                + ")");
        return out.toString();
    }

    private static String blocks(Feature feature) {
        notEmpty(feature.blocks(), "blocks", feature);
        StringBuilder out = new StringBuilder("""
                | Block | What it is | Its lines, in order | Has one at least of |
                |---|---|---|---|
                """);
        for (Block block : feature.blocks()) {
            row(out, code(block.name()), cell(block.meaning()), block.entry().isEmpty()
                    ? cell(String.join(", then ", block.sections())) : "entries: " + code(written(block.entry())),
                    block.atLeastOne() == null ? "" : "a " + cell(block.atLeastOne()));
        }
        return out.toString();
    }

    private static String slots(Feature feature) {
        notEmpty(feature.slots(), "slots", feature);
        StringBuilder out = new StringBuilder("| Slot | What is written there |\n|---|---|\n");
        for (SlotKind slot : feature.slots()) {
            row(out, code(slot.kind()), cell(slot.meaning()));
        }
        return out.toString();
    }

    private static String words(Feature feature, Language language) {
        StringBuilder out = new StringBuilder("""
                | Word | Stands in | Written | Rules | Meaning |
                |---|---|---|---|---|
                """);
        for (Word word : feature.words()) {
            List<Part> parts = new ArrayList<>();
            parts.add(Part.keyword(word.word()));
            parts.addAll(word.follows());
            row(out, code(word.word()), in(word, language), code(written(parts)), rules(word, feature),
                    cell(word.meaning()));
        }
        return out.toString();
    }

    private static String takes(Feature feature, Language language) {
        notEmpty(feature.takes(), "words of other features", feature);
        StringBuilder out = new StringBuilder("""
                | Word | Of | Stands in | Written | Rules | Meaning |
                |---|---|---|---|---|---|
                """);
        for (Feature.Taken taken : feature.takes()) {
            Word word = taken.word();
            List<Part> parts = new ArrayList<>();
            parts.add(Part.keyword(word.word()));
            parts.addAll(word.follows());
            Feature owner = language.feature(taken.owner());
            row(out, code(word.word()), code(taken.owner()), in(word, language), code(written(parts)),
                    rules(word, owner == null ? feature : owner), cell(word.meaning()));
        }
        return out.toString();
    }

    private static String reserved(Feature feature) {
        notEmpty(feature.reserved(), "reserved words", feature);
        StringJoiner words = new StringJoiner(", ", "", "\n");
        feature.reserved().forEach(word -> words.add(code(word)));
        return words.toString();
    }

    private static String queries(Feature feature) {
        Feature.Queries queries = feature.queries();
        if (queries == null) {
            throw new IllegalArgumentException(feature.name() + " is not a query language");
        }
        StringBuilder out = new StringBuilder("| | |\n|---|---|\n");
        row(out, "Reads", queries.readsInput() ? "the text of the query before it in a pipeline, which it must have"
                : "the document at hand: the response, an item or the element of an each");
        row(out, "Gives", cell(queries.gives()));
        row(out, "Bindings", queries.takesBindings() ? "yes: `with { name }`, read as `$name`" : "no");
        row(out, "Splits", queries.splits() ? "yes: it can be the split of `items` and `each`"
                : "no: it gives one value");
        return out.toString();
    }

    private static String options(Feature feature) {
        notEmpty(feature.options(), "options", feature);
        StringBuilder out = new StringBuilder("| Option | Type | Required | What it is |\n|---|---|---|---|\n");
        for (FeatureOption option : feature.options()) {
            row(out, code(option.name()), cell(option.type()), option.required() ? "yes" : "no",
                    cell(option.meaning()));
        }
        return out.toString();
    }

    private static String codes(Feature feature) {
        notEmpty(feature.codes(), "codes", feature);
        StringBuilder out = new StringBuilder("| Code | What is wrong |\n|---|---|\n");
        for (DiagnosticCode code : feature.codes()) {
            row(out, code(code.code()), cell(code.meaning()));
        }
        return out.toString();
    }

    // where a word stands: its block and the section of its lines, or a query or a value
    private static String in(Word word, Language language) {
        Block block = language.block(word.in());
        if (block == null) {
            return "a " + word.in();
        }
        return code(block.name()) + ", " + cell(block.sections().get(word.order()));
    }

    // the rules of a word of a feature: required, once, what it excludes, its default, and the minor it came in
    private static String rules(Word word, Feature feature) {
        StringJoiner rules = new StringJoiner("; ");
        if (word.required()) {
            rules.add("required");
        }
        if (!word.repeats()) {
            rules.add("once");
        }
        if (!word.excludes().isEmpty()) {
            StringJoiner excluded = new StringJoiner(", ", "not with ", "");
            word.excludes().forEach(other -> excluded.add(code(other)));
            rules.add(excluded.toString());
        }
        if (word.byDefault() != null) {
            rules.add("without it: " + code(word.byDefault()));
        }
        if (word.since() > 0) {
            rules.add("since " + code(feature.name() + " " + new Version(feature.version().major(), word.since())
                    .written()));
        }
        return rules.toString();
    }

    /**
     * Parts as the grammar writes them: a word and a sign in quotes, a slot by its kind, {@code [ ... ]} for an
     * option, {@code ( a | b )} for a choice, <code>a { "," a }</code> for a repeat, and a block as
     * <code>"{" name-block "}"</code>.
     *
     * @param parts the parts
     * @return the text
     */
    static String written(List<Part> parts) {
        StringJoiner out = new StringJoiner(" ");
        for (Part part : parts) {
            out.add(written(part));
        }
        return out.toString();
    }

    private static String written(Part part) {
        return switch (part) {
            case Part.Keyword(var word) -> "\"" + word + "\"";
            case Part.Sign(var sign) -> "\"" + sign + "\"";
            case Part.Slot(var kind, _, _) -> kind;
            case Part.Option(var parts) -> "[ " + written(parts) + " ]";
            case Part.Choice(var alternatives) -> {
                StringJoiner choices = new StringJoiner(" | ", "( ", " )");
                alternatives.forEach(parts -> choices.add(written(parts)));
                yield choices.toString();
            }
            case Part.Repeat(var parts, var separator) -> written(parts) + " { \"" + separator + "\" "
                    + written(parts) + " }";
            case Part.Opens(var block) -> "\"{\" " + block + "-block \"}\"";
        };
    }

    private static void notEmpty(List<?> list, String what, Feature feature) {
        if (list.isEmpty()) {
            throw new IllegalArgumentException(feature.name() + " has no " + what);
        }
    }

    private static void row(StringBuilder out, String... cells) {
        out.append('|');
        for (String cell : cells) {
            out.append(' ').append(cell).append(" |");
        }
        out.append('\n');
    }

    // a text in a cell, shown as it is: a backslash, a backtick, * and _ are escaped, as is a | that would end the
    // cell, and a < is written as its entity, so that it starts no tag
    private static String cell(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '\\', '`', '*', '_', '|' -> out.append('\\').append(c);
                case '<' -> out.append("&lt;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    // a text in a code span of a cell, where nothing is an escape but the \| a table reads as a | of the text; a
    // backtick would end the span, so a text with one is refused, as a table with nothing in it is
    private static String code(String text) {
        if (text.indexOf('`') >= 0) {
            throw new IllegalArgumentException("a table writes this as code, which cannot hold a backtick: " + text);
        }
        return "`" + text.replace("|", "\\|") + "`";
    }
}
