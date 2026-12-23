package io.descoped.dc.testkit.language;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The shape of the reference of a feature: it opens with {@value #AN_EXAMPLE}, a text in a {@code dc} block that uses
 * the feature, and then its {@value #GRAMMAR}; the grammar of a query language, a fetcher or a connector writes each
 * word of its generated tables as the column Syntax writes it, and no other word.
 */
final class FeaturePage {

    static final String AN_EXAMPLE = "## An example";
    static final String GRAMMAR = "## Grammar";

    private static final String GENERATED = "<!-- generated ";

    // the kinds whose grammar is held to the words of their tables; the grammars of dc's built-in features are held by
    // data-collector-dsl's GrammarTest, which parses every production
    private static final Set<String> WORD_KINDS = Set.of("query-language", "fetcher", "connector");

    private static final Pattern KIND = Pattern.compile("(?m)^\\| Kind \\| ([a-z-]+) \\|$");

    private static final Pattern TOKEN = Pattern.compile("\"[^\"]*\"|[()\\[\\]{}|;=]|[^\\s\"()\\[\\]{}|;=]+");

    private FeaturePage() {
    }

    /**
     * Checks the shape of a reference and, for a kind that has words of its own, its grammar against its tables.
     *
     * @param name     the name of the document in a failure
     * @param document the document
     */
    static void assertShape(String name, String document) {
        List<String> headings = headings(document);
        if (headings.size() < 2 || !headings.get(0).equals(AN_EXAMPLE) || !headings.get(1).equals(GRAMMAR)) {
            fail(name + ": the reference opens with " + AN_EXAMPLE + ", a specification that uses the feature, and "
                    + "then its "
                    + GRAMMAR + ", but its first sections are " + headings.subList(0, Math.min(2, headings.size())));
        }
        String example = document.split(AN_EXAMPLE + "\n", 2)[1].split(GRAMMAR + "\n", 2)[0];
        assertTrue(example.contains("```dc\n"), () -> name + ": " + AN_EXAMPLE + " has no specification in a dc block");
        Matcher kind = KIND.matcher(document);
        if (kind.find() && WORD_KINDS.contains(kind.group(1))) {
            assertWords(name, document);
        }
    }

    private static void assertWords(String name, String document) {
        Set<String> written = new TreeSet<>(written(name, document, "words"));
        if (document.contains(GENERATED + "takes -->")) {
            written.addAll(written(name, document, "takes"));
        }
        String[] fenced = document.split(GRAMMAR + "\n", 2)[1].split("```", 3);
        assertTrue(fenced.length == 3, () -> name + ": " + GRAMMAR + " holds no block of productions");
        String block = fenced[1];
        List<String> alternatives = alternatives(name, block.substring(block.indexOf('\n') + 1));
        Set<String> missing = new TreeSet<>(written);
        alternatives.forEach(missing::remove);
        Set<String> unknown = alternatives.stream()
                .filter(alternative -> alternative.startsWith("\"") && !written.contains(alternative))
                .collect(Collectors.toCollection(TreeSet::new));
        assertTrue(missing.isEmpty(), () -> name + ": keywords its grammar does not write as its tables do: "
                + missing);
        assertTrue(unknown.isEmpty(), () -> name + ": alternatives that are no keyword of its tables: " + unknown);
    }

    // the headings of the second level of a document, outside its fenced blocks (also those indented in a list)
    static List<String> headings(String document) {
        List<String> headings = new ArrayList<>();
        boolean fenced = false;
        for (String line : document.lines().toList()) {
            if (line.strip().startsWith("```")) {
                fenced = !fenced;
            } else if (!fenced && line.startsWith("## ")) {
                headings.add(line.strip());
            }
        }
        return headings;
    }

    // the column "Syntax" of a generated table of a document, each cell in the tokens of the grammar
    private static List<String> written(String name, String document, String table) {
        String[] parts = document.split(GENERATED + table + " -->\n", 2);
        assertTrue(parts.length == 2, () -> name + ": the generated table " + table + " is missing");
        List<String> lines = parts[1].split("<!-- end generated", 2)[0].lines().toList();
        List<String> header = cells(lines.getFirst());
        int column = header.indexOf("Syntax");
        assertTrue(column > 0, () -> name + ": the table " + table + " has no column Syntax: " + header);
        List<String> written = new ArrayList<>();
        for (String row : lines.subList(2, lines.size())) {
            String cell = cells(row).get(column);
            written.add(String.join(" ", tokens(cell.substring(1, cell.length() - 1).replace("\\|", "|"))));
        }
        return written;
    }

    // the cells of a row of a table; a | escaped with a backslash stays in its cell
    private static List<String> cells(String row) {
        String[] cells = row.split("(?<!\\\\)\\|", -1);
        return Arrays.stream(cells, 1, cells.length - 1).map(String::strip).toList();
    }

    // the alternatives of every production of a grammar, each in the tokens of the grammar
    static List<String> alternatives(String name, String grammar) {
        List<String> tokens = tokens(grammar);
        List<String> alternatives = new ArrayList<>();
        int at = 0;
        while (at < tokens.size()) {
            if (at + 1 >= tokens.size() || !tokens.get(at + 1).equals("=")) {
                fail(name + ": a production is a name, = and its alternatives, near " + tokens.get(at));
            }
            at += 2;
            List<String> alternative = new ArrayList<>();
            int depth = 0;
            for (; depth > 0 || !tokens.get(at).equals(";"); at++) {
                if (at + 1 >= tokens.size()) {
                    fail(name + ": a production ends with ;");
                }
                String token = tokens.get(at);
                if (depth == 0 && token.equals("|")) {
                    alternatives.add(String.join(" ", alternative));
                    alternative.clear();
                } else {
                    depth += switch (token) {
                        case "(", "[", "{" -> 1;
                        case ")", "]", "}" -> -1;
                        default -> 0;
                    };
                    alternative.add(token);
                }
            }
            alternatives.add(String.join(" ", alternative));
            at++;
        }
        return alternatives;
    }

    // the tokens of a text in the notation of the grammar: a word or a sign in quotes, a sign of the notation, or a
    // run of other characters, so a production written without spaces reads as one written with them
    private static List<String> tokens(String grammar) {
        Matcher token = TOKEN.matcher(grammar);
        List<String> tokens = new ArrayList<>();
        while (token.find()) {
            tokens.add(token.group());
        }
        return tokens;
    }
}
