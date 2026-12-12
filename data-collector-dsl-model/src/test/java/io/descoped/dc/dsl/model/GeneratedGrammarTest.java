package io.descoped.dc.dsl.model;

import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Made-up connectors: from a seed, {@value #CASES} connector features within the rules of the language, each with
 * texts generated from its parts (every option written or left out, an alternative of each choice, one to three
 * values of a repeat, a value of each kind of slot, a login among them, which makes the connector build on
 * {@code auth} and its texts name it, a block of its own), and each text must read with no diagnostic,
 * print with none, print in the formatter's layout, and read back to the same model. A case that breaks one is
 * printed with its seed and number, its tables and its text: {@code -Dgrammar.seed=... -Dgrammar.case=...} runs it
 * again alone, {@code -Dgrammar.cases=...} runs more.
 */
class GeneratedGrammarTest {

    private static final int CASES = 200;
    private static final int TEXTS = 4;

    private static final List<String> WORDS = List.of("red", "green", "blue", "cyan", "magenta", "yellow", "black",
            "white", "orange", "purple");
    private static final List<String> KEYWORDS = List.of("alpha", "bravo", "charlie", "delta", "echo", "foxtrot",
            "golf", "hotel", "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa");
    private static final List<String> KINDS = List.of("name", "data-name", "string", "number", "duration", "value",
            "login");

    @Test
    void madeUpConnectorsReadAndPrintBackToThemselves() {
        long seed = Long.getLong("grammar.seed", 1);
        Integer only = Integer.getInteger("grammar.case");
        int cases = Integer.getInteger("grammar.cases", CASES);
        List<String> failures = new ArrayList<>();
        // case n is the same case whatever the count: one alone runs whatever -Dgrammar.cases says
        for (int number : only != null ? List.of(only) : IntStream.range(0, cases).boxed().toList()) {
            Random random = new Random(seed * 1_000_003L + number);
            Generated generated = new Generated(random, "gen" + number);
            Feature feature = generated.feature();
            Language language;
            try {
                language = with(feature);
            } catch (IllegalArgumentException e) {
                failures.add(describe(seed, number, feature, "the language refuses the tables: " + e.getMessage()));
                continue;
            }
            for (int t = 0; t < TEXTS; t++) {
                String text = generated.text();
                String failure = failure(text, language);
                if (failure != null) {
                    failures.add(describe(seed, number, feature, failure + "\n" + text));
                    break;
                }
            }
        }
        assertEquals(List.of(), failures.stream().limit(1).toList(), failures.size() + " cases fail");
    }

    private static String failure(String text, Language language) {
        ReadResult read = SpecificationReader.read("gen.dc", text, language);
        if (!read.diagnostics().isEmpty()) {
            return "read: " + read.diagnostics();
        }
        Specification model = read.specification();
        PrintResult printed = SpecificationPrinter.print(model, language);
        if (!printed.diagnostics().isEmpty()) {
            return "printed: " + printed.diagnostics();
        }
        if (!printed.text().equals(SpecificationFormatter.format("gen.dc", printed.text(), language).text())) {
            return "the printed text is not in the formatter's layout:\n" + printed.text();
        }
        ReadResult again = SpecificationReader.read("gen.dc", printed.text(), language);
        if (!again.diagnostics().isEmpty() || !model.equals(again.specification())) {
            return "the printed text reads back to another model " + again.diagnostics() + ":\n" + printed.text();
        }
        return null;
    }

    private static Language with(Feature connector) {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(connector);
        return new Language(features);
    }

    private static String describe(long seed, int number, Feature feature, String failure) {
        return "-Dgrammar.seed=" + seed + " -Dgrammar.case=" + number + ": " + failure + "\nthe words: "
                + feature.words();
    }

    // a connector made up from a random source, and texts of it
    private static final class Generated {

        private final Random random;
        private final String name;
        private final String inner;
        private final List<Word> words = new ArrayList<>();
        private Feature feature;

        Generated(Random random, String name) {
            this.random = random;
            this.name = name;
            this.inner = name + "-inner";
        }

        Feature feature() {
            if (feature != null) {
                return feature;
            }
            List<String> names = new ArrayList<>(WORDS);
            java.util.Collections.shuffle(names, random);
            int count = 1 + random.nextInt(4);
            boolean opens = random.nextBoolean();
            for (int i = 0; i < count; i++) {
                List<Part> parts = parts();
                if (opens && i == 0) {
                    parts.add(Part.opens(inner));
                }
                words.add(word(names.get(i), name, parts));
            }
            List<Block> blocks = new ArrayList<>();
            blocks.add(new Block(name, "the " + name, "A made-up connector's function.", List.of("first", "second"),
                    null, List.of()));
            if (opens) {
                blocks.add(new Block(inner, "the inner block", "A made-up block.", List.of("lines"), null,
                        List.of()));
                int lines = 1 + random.nextInt(2);
                for (int i = 0; i < lines; i++) {
                    words.add(new Word(names.get(count + i), inner, "line", 0, parts(), false, random.nextBoolean(),
                            List.of(), null, "A made-up line.", List.of(), 0));
                }
            }
            // a slot that names a login: the connector builds on auth
            List<String> buildsOn = words.stream().anyMatch(word -> namesALogin(word.follows()))
                    ? List.of("api", "auth") : List.of("api");
            feature = Feature.connector(name, Version.of(1), "Made up", "A made-up connector.", buildsOn,
                    blocks, words, List.of(), List.of());
            return feature;
        }

        private static boolean namesALogin(List<Part> parts) {
            return parts.stream().anyMatch(part -> switch (part) {
                case Part.Slot(var kind, _, _) -> kind.equals("login");
                case Part.Option(var inner) -> namesALogin(inner);
                case Part.Repeat(var inner, _) -> namesALogin(inner);
                case Part.Choice(var choices) -> choices.stream().anyMatch(Generated::namesALogin);
                case Part.Keyword _, Part.Sign _, Part.Opens _ -> false;
            });
        }

        private Word word(String word, String in, List<Part> parts) {
            return new Word(word, in, "line", random.nextInt(2), parts, random.nextInt(4) == 0, random.nextBoolean(),
                    List.of(), null, "A made-up word.", List.of(), 0);
        }

        // the parts of a word: each keyword used once in it, and each slot named once
        private List<Part> parts() {
            List<String> keywords = new ArrayList<>(KEYWORDS);
            java.util.Collections.shuffle(keywords, random);
            int[] slot = {0};
            // the sign = starts one option of a word at most: the first keyword or sign of each is the word's own
            boolean equals = false;
            List<Part> parts = new ArrayList<>();
            int count = random.nextInt(4);
            for (int i = 0; i < count; i++) {
                int pick = random.nextInt(6);
                if (pick == 5 && equals) {
                    pick = 2;
                }
                equals |= pick == 5;
                parts.add(switch (pick) {
                    case 0 -> Part.keyword(keywords.removeFirst());
                    case 1 -> slot(slot);
                    case 2 -> Part.option(Part.keyword(keywords.removeFirst()), slot(slot));
                    case 3 -> random.nextBoolean()
                            ? Part.choice(List.of(Part.keyword(keywords.removeFirst())),
                            List.of(Part.keyword(keywords.removeFirst()), slot(slot)))
                            : Part.choice(List.of(Part.keyword(keywords.removeFirst())), List.of(repeat(slot)));
                    case 4 -> repeat(slot);
                    default -> Part.option(Part.sign("="), slot(slot));
                });
            }
            return parts;
        }

        private Part slot(int[] slot) {
            String kind = KINDS.get(random.nextInt(KINDS.size()));
            return Part.named("s" + slot[0]++, kind, "a " + kind);
        }

        private Part repeat(int[] slot) {
            return Part.repeat(slot(slot));
        }

        String text() {
            StringBuilder text = new StringBuilder();
            String auth = feature().buildsOn().contains("auth") ? "auth 1, " : "";
            text.append("specification GEN \"generated\" {\n  uses api 1, ").append(auth).append(name).append(" 1\n")
                    .append("  topic \"gen\"\n\n  ").append(name).append(" f {\n");
            lines(name, "    ", text);
            text.append("  }\n}\n");
            return text.toString();
        }

        private void lines(String block, String indent, StringBuilder text) {
            for (int section = 0; section < 2; section++) {
                for (Word word : words) {
                    if (!word.in().equals(block) || (block.equals(name) && word.order() != section)
                            || (!block.equals(name) && section > 0)) {
                        continue;
                    }
                    int times = word.required() ? 1 : random.nextInt(2);
                    if (word.repeats() && random.nextBoolean()) {
                        times++;
                    }
                    if (block.equals(name) && words.getFirst() == word && word.follows().stream()
                            .anyMatch(Part.Opens.class::isInstance)) {
                        times = Math.max(times, 1);
                    }
                    for (int i = 0; i < times; i++) {
                        text.append(indent).append(word.word());
                        parts(word.follows(), indent, text);
                        text.append("\n");
                    }
                }
            }
        }

        private void parts(List<Part> parts, String indent, StringBuilder text) {
            for (Part part : parts) {
                switch (part) {
                    case Part.Keyword(var word) -> text.append(' ').append(word);
                    case Part.Sign(var sign) -> text.append(' ').append(sign);
                    case Part.Slot(var kind, _, _) -> text.append(' ').append(value(kind));
                    case Part.Option(var optional) -> {
                        if (random.nextBoolean()) {
                            parts(optional, indent, text);
                        }
                    }
                    case Part.Choice(var choices) -> parts(choices.get(random.nextInt(choices.size())), indent, text);
                    case Part.Repeat(var repeated, var separator) -> {
                        int times = 1 + random.nextInt(3);
                        for (int i = 0; i < times; i++) {
                            parts(repeated, indent, text);
                            if (i < times - 1) {
                                text.append(separator);
                            }
                        }
                    }
                    case Part.Opens _ -> {
                        text.append(" {\n");
                        lines(inner, indent + "  ", text);
                        text.append(indent).append('}');
                    }
                }
            }
        }

        private String value(String kind) {
            int n = random.nextInt(1000);
            return switch (kind) {
                case "name" -> "v" + n;
                case "data-name" -> random.nextBoolean() ? "v" + n : "\"plain text " + n + "\"";
                case "string" -> "\"text " + n + "\"";
                case "number" -> Integer.toString(n);
                case "duration" -> (1 + n) + List.of("s", "m", "h", "ms").get(random.nextInt(4));
                case "login" -> "login" + n;
                default -> random.nextBoolean() ? "\"value " + n + "\"" : Integer.toString(n);
            };
        }
    }

    // the generator holds to the rules, every case's tables a connector the language takes, and its texts are not
    // empty: they hold lines, nested lines among them
    @Test
    void theMadeUpTablesKeepTheRulesAndTheirTextsHoldLines() {
        Set<String> names = new HashSet<>();
        int lines = 0;
        int nested = 0;
        for (int number = 0; number < 20; number++) {
            Generated generated = new Generated(new Random(number), "gen" + number);
            Feature feature = generated.feature();
            Language language = with(feature);
            names.add(feature.name());
            Specification model = SpecificationReader.read("gen.dc", generated.text(), language).specification();
            for (Line line : ((Connector) model.functions().get("f")).lines()) {
                lines++;
                nested += line.lines().size();
            }
        }
        assertEquals(20, names.size());
        assertTrue(lines > 20 && nested > 0, "lines are written: " + lines + ", " + nested);
    }
}
