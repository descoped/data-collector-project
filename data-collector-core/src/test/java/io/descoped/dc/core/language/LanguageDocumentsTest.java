package io.descoped.dc.core.language;

import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.FeatureTables;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.SlotKind;
import io.descoped.dc.dsl.language.TextMateGrammar;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.test.language.LanguageDocuments;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The documents of the features dc has, in {@code docs/language}, are written from the tables of the language and
 * never by hand: each feature's JSON document is the file {@code <name>-<version>.json} and has the form of
 * {@code feature.schema.json}; no file is left of a feature dc does not have; each feature's Markdown document,
 * {@code <name>.md}, holds its tables as {@link FeatureTables} writes them; and what a table names (a code, a block,
 * a kind of slot) is defined; and the TextMate grammar of the language, {@code dc.tmLanguage.json}, is written from the
 * same tables. {@code -Dgolden.update=true} writes the files.
 */
class LanguageDocumentsTest {

    // the features dc has, in the order LanguageFeatures gives them: data-collector-query-css is on the path of these
    // tests, as it is in the server
    private static final List<String> FEATURES = List.of("core", "api", "crawl", "journey", "auth", "css", "jq", "regex",
            "xpath");

    private static List<Feature> features() {
        return LanguageFeatures.installed().features();
    }

    @Test
    void everyFeatureOfDcHasItsJsonDocument() {
        assertEquals(FEATURES, features().stream().map(Feature::name).toList());
        for (Feature feature : features()) {
            LanguageDocuments.assertDocument(FeatureDocument.json(feature),
                    LanguageDocuments.directory().resolve(FeatureDocument.fileName(feature)));
        }
    }

    @Test
    void noJsonDocumentIsLeftOfAFeatureDcDoesNotHave() throws IOException {
        Set<String> expected = features().stream().map(FeatureDocument::fileName)
                .collect(Collectors.toCollection(TreeSet::new));
        expected.add("feature.schema.json");
        expected.add(TextMateGrammar.FILE_NAME);
        try (Stream<Path> files = Files.list(LanguageDocuments.directory())) {
            Set<String> found = files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".json"))
                    .collect(Collectors.toCollection(TreeSet::new));
            assertEquals(expected, found);
        }
    }

    // the TextMate grammar that the site and editors colour a text with is written from the same tables
    @Test
    void theGrammarOfTheColoursIsWrittenFromTheTables() {
        LanguageDocuments.assertGolden(TextMateGrammar.json(features()),
                LanguageDocuments.directory().resolve(TextMateGrammar.FILE_NAME));
    }

    @Test
    void everyFeatureOfDcHasItsTablesInItsMarkdownDocument() {
        for (Feature feature : features()) {
            Path markdown = LanguageDocuments.directory().resolve(feature.name() + ".md");
            assertTrue(Files.isRegularFile(markdown), () -> "no document " + markdown);
            LanguageDocuments.assertGolden(tables(LanguageDocuments.read(markdown), feature, markdown), markdown);
        }
    }

    // the document with each of its tables as the feature gives it; every table the feature has must stand in it
    private static String tables(String document, Feature feature, Path file) {
        String text = document;
        for (String section : sections(feature)) {
            String start = FeatureTables.start(section) + "\n";
            String end = FeatureTables.end(section);
            int from = text.indexOf(start);
            int to = from < 0 ? -1 : text.indexOf(end, from);
            if (from < 0 || to < from) {
                fail(file.getFileName() + " has no table " + section + " between the lines " + start.strip() + " and "
                        + end);
            }
            text = text.substring(0, from + start.length()) + FeatureTables.section(section, feature, BuiltIn.LANGUAGE)
                    + text.substring(to);
        }
        for (String section : FeatureTables.SECTIONS) {
            if (!sections(feature).contains(section) && text.contains(FeatureTables.start(section))) {
                fail(file.getFileName() + " has a table " + section + ", which " + feature.use() + " has nothing for");
            }
        }
        return text;
    }

    private static List<String> sections(Feature feature) {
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
        sections.add("codes");
        return sections;
    }

    @Test
    void whatAFeatureNamesIsDefined() {
        assertEquals(List.of(), undefined(features()));
    }

    // the document of a connector, which a plug-in brings, has the form of every feature's: its kind, what it builds
    // on, and the names of its slots
    @Test
    void theDocumentOfAConnectorFitsTheSchema() {
        Feature connector = Feature.connector("shop", Version.of(1), "A shop", "Reads a made-up shop.",
                List.of("api"), List.of(new Block("shop", "the shop", "What a shop's function reads.",
                        List.of("the lines"), null, List.of())),
                List.of(io.descoped.dc.dsl.language.WordBuilder.word("aisle", "shop", "line", 0)
                        .follows(Part.named("name", "string", "the aisle"), Part.option(Part.keyword("every"),
                                Part.named("period", "duration", "how often")))
                        .means("An aisle that is read.").codes("shop.no-aisle").build()),
                List.of(), List.of(new DiagnosticCode("shop.no-aisle", "An aisle the shop does not have.")));
        String document = FeatureDocument.json(connector);
        assertEquals(List.of(), LanguageDocuments.schema().errors(document), document);
        assertTrue(document.contains("\"kind\": \"connector\""), document);
    }

    // a name misspelt in a table is found: each feature below breaks one rule of undefined, and only that one
    @Test
    void aMisspeltNameInATableIsFound() {
        Word good = word("good", "test", "line", 0, List.of(Part.slot("name", "a name")), List.of(), List.of());
        Map<String, Feature> broken = new LinkedHashMap<>();
        broken.put("the word bad of test 1 stands in tset, which is no block",
                test(word("bad", "tset", "line", 0, List.of(), List.of(), List.of()), block(null, List.of())));
        broken.put("the word bad of test 1 stands in section 2 of test, which has 1",
                test(word("bad", "test", "line", 2, List.of(), List.of(), List.of()), block(null, List.of())));
        broken.put("the word bad of test 1 excludes godo, which does not stand in test",
                test(word("bad", "test", "line", 0, List.of(), List.of("godo"), List.of()), block(null, List.of())));
        broken.put("the block test of test 1 has one at least of the group lnie, which no word of it is in",
                test(good, block("lnie", List.of())));
        broken.put("the word bad of test 1 opens fed, which no feature defines",
                test(word("bad", "test", "line", 0, List.of(Part.opens("fed")), List.of(), List.of()),
                        block(null, List.of())));
        broken.put("the word bad of test 1 has a slot nmae, which no feature defines",
                test(word("bad", "test", "line", 0, List.of(Part.option(Part.slot("nmae", "a name"))), List.of(),
                        List.of()), block(null, List.of())));
        broken.put("the block test of test 1 has an entry slot vlaue, which no feature defines",
                test(good, block(null, List.of(Part.slot("vlaue", "a value")))));
        broken.put("the word bad of test 1 gives check.nope, which neither it nor the core defines",
                test(word("bad", "test", "line", 0, List.of(), List.of(), List.of("check.nope")),
                        block(null, List.of())));
        for (Map.Entry<String, Feature> each : broken.entrySet()) {
            List<Feature> features = new ArrayList<>(features());
            features.add(each.getValue());
            assertEquals(List.of(each.getKey()), undefined(features), each.getKey());
        }
    }

    private static Word word(String name, String in, String group, int order, List<Part> follows,
                             List<String> excludes, List<String> codes) {
        return new Word(name, in, group, order, follows, false, true, excludes, null, "A word.", codes, 0);
    }

    private static Block block(String atLeastOne, List<Part> entry) {
        return new Block("test", "the test", "A block.", List.of("the lines"), atLeastOne, entry);
    }

    // a domain of one block, test, with the word good and another word
    private static Feature test(Word word, Block block) {
        List<Word> words = word.word().equals("good") ? List.of(word)
                : List.of(word("good", "test", "line", 0, List.of(), List.of(), List.of()), word);
        return new Feature("test", Version.of(1), Feature.Kind.DOMAIN, "Test", "A test.", List.of(), null,
                List.of(block), List.of(), words, List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    /**
     * What the tables of the features name that none of them defines: a block a word stands in or opens, a section of
     * its block past the last, a word it excludes that does not stand in its block, a group a block has one of at
     * least that no word of it is in, a kind of slot of a word or of an entry, and a code a word gives that neither its
     * feature nor the core lists, and a code a feature lists twice.
     */
    private static List<String> undefined(List<Feature> features) {
        Map<String, Block> blocks = new LinkedHashMap<>();
        features.forEach(feature -> feature.blocks().forEach(block -> blocks.put(block.name(), block)));
        Set<String> slots = features.stream().flatMap(feature -> feature.slots().stream()).map(SlotKind::kind)
                .collect(Collectors.toSet());
        List<Word> all = new ArrayList<>(features.stream().flatMap(feature -> feature.words().stream()).toList());
        features.forEach(feature -> feature.takes().forEach(taken -> all.add(taken.word())));
        Map<String, Set<String>> codesOf = new LinkedHashMap<>();
        features.forEach(feature -> codesOf.put(feature.name(), codes(feature)));
        Set<String> coreCodes = codes(CoreFeature.FEATURE);
        List<String> found = new ArrayList<>();
        for (Feature feature : features) {
            String of = " of " + feature.use();
            Set<String> codes = codes(feature);
            if (codes.size() != feature.codes().size()) {
                found.add(feature.use() + " lists a code twice");
            }
            for (Block block : feature.blocks()) {
                if (block.atLeastOne() != null && all.stream().noneMatch(word -> word.in().equals(block.name())
                        && word.group().equals(block.atLeastOne()))) {
                    found.add("the block " + block.name() + of + " has one at least of the group "
                            + block.atLeastOne() + ", which no word of it is in");
                }
                slots(block.entry()).stream().filter(slot -> !slots.contains(slot)).forEach(slot -> found.add(
                        "the block " + block.name() + of + " has an entry slot " + slot + ", which no feature"
                                + " defines"));
            }
            // a word a feature takes from another gives the codes of the feature that owns it, or of the one that takes it
            List<Map.Entry<Word, Set<String>>> checked = new ArrayList<>();
            feature.words().forEach(word -> checked.add(Map.entry(word, codes)));
            for (Feature.Taken taken : feature.takes()) {
                Set<String> either = new HashSet<>(codes);
                either.addAll(codesOf.getOrDefault(taken.owner(), Set.of()));
                checked.add(Map.entry(taken.word(), either));
            }
            for (Map.Entry<Word, Set<String>> each : checked) {
                Word word = each.getKey();
                Set<String> given = each.getValue();
                String the = "the word " + word.word() + of;
                Block in = blocks.get(word.in());
                if (in == null && !word.in().equals(CoreFeature.VALUE) && !word.in().equals(ApiFeature.QUERY)
                        && !word.in().equals(ApiFeature.SIGNER)) {
                    found.add(the + " stands in " + word.in() + ", which is no block");
                }
                if (in != null && word.order() >= in.sections().size()) {
                    found.add(the + " stands in section " + word.order() + " of " + in.name() + ", which has "
                            + in.sections().size());
                }
                for (String excluded : word.excludes()) {
                    if (all.stream().noneMatch(other -> other.in().equals(word.in())
                            && other.word().equals(excluded))) {
                        found.add(the + " excludes " + excluded + ", which does not stand in " + word.in());
                    }
                }
                opened(word.follows()).stream().filter(block -> !blocks.containsKey(block)).forEach(block ->
                        found.add(the + " opens " + block + ", which no feature defines"));
                slots(word.follows()).stream().filter(slot -> !slots.contains(slot)).forEach(slot ->
                        found.add(the + " has a slot " + slot + ", which no feature defines"));
                word.codes().stream().filter(code -> !given.contains(code) && !coreCodes.contains(code))
                        .forEach(code -> found.add(the + " gives " + code + ", which neither it nor the core"
                                + " defines"));
            }
        }
        return found;
    }

    // every part, nested parts too, in order
    private static List<Part> flat(List<Part> parts) {
        List<Part> all = new ArrayList<>(parts);
        for (int i = 0; i < all.size(); i++) {
            switch (all.get(i)) {
                case Part.Option option -> all.addAll(option.parts());
                case Part.Choice choice -> choice.choices().forEach(all::addAll);
                case Part.Repeat repeat -> all.addAll(repeat.parts());
                case Part.Keyword _ -> {
                    // a word of the statement
                }
                case Part.Sign _ -> {
                    // a sign of the statement
                }
                case Part.Slot _ -> {
                    // a slot, which slots reads
                }
                case Part.Opens _ -> {
                    // a block, which opened reads
                }
            }
        }
        return all;
    }

    private static List<String> slots(List<Part> parts) {
        return flat(parts).stream().filter(Part.Slot.class::isInstance).map(part -> ((Part.Slot) part).kind())
                .toList();
    }

    private static List<String> opened(List<Part> parts) {
        return flat(parts).stream().filter(Part.Opens.class::isInstance).map(part -> ((Part.Opens) part).block())
                .toList();
    }

    private static Set<String> codes(Feature feature) {
        return feature.codes().stream().map(DiagnosticCode::code).collect(Collectors.toCollection(HashSet::new));
    }
}
