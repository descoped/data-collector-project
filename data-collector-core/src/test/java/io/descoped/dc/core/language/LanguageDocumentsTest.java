package io.descoped.dc.core.language;

import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.FeatureTables;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.SlotKind;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.test.language.LanguageDocuments;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
 * a kind of slot) is defined. {@code -Dgolden.update=true} writes the files.
 */
class LanguageDocumentsTest {

    // the features dc has, in the order LanguageFeatures gives them: data-collector-query-css is on the path of these
    // tests, as it is in the server
    private static final List<String> FEATURES = List.of("core", "api", "css", "jq", "regex", "xpath");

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
        try (Stream<Path> files = Files.list(LanguageDocuments.directory())) {
            Set<String> found = files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".json"))
                    .collect(Collectors.toCollection(TreeSet::new));
            assertEquals(expected, found);
        }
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
            text = text.substring(0, from + start.length()) + FeatureTables.section(section, feature)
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
        Set<String> blocks = Language.BUILT_IN.features().stream().flatMap(feature -> feature.blocks().stream())
                .map(Block::name).collect(Collectors.toSet());
        Set<String> builtInSlots = Language.BUILT_IN.features().stream().flatMap(feature -> feature.slots().stream())
                .map(SlotKind::kind).collect(Collectors.toSet());
        Set<String> coreCodes = codes(CoreFeature.FEATURE);
        for (Feature feature : features()) {
            Set<String> codes = codes(feature);
            assertEquals(feature.codes().size(), codes.size(), () -> feature.use() + " lists a code twice");
            for (Word word : feature.words()) {
                for (String code : word.codes()) {
                    assertTrue(codes.contains(code) || coreCodes.contains(code), () -> "the word " + word.word()
                            + " of " + feature.use() + " gives " + code + ", which neither it nor the core defines");
                }
                List<Part> parts = new ArrayList<>(word.follows());
                for (int i = 0; i < parts.size(); i++) {
                    switch (parts.get(i)) {
                        case Part.Opens opens -> assertTrue(blocks.contains(opens.block()), () -> "the word "
                                + word.word() + " opens " + opens.block() + ", which no feature defines");
                        case Part.Slot slot -> assertTrue(builtInSlots.contains(slot.kind()), () -> "the word "
                                + word.word() + " of " + feature.use() + " has a slot " + slot.kind()
                                + ", which neither the core nor api defines");
                        case Part.Option option -> parts.addAll(option.parts());
                        case Part.Choice choice -> choice.choices().forEach(parts::addAll);
                        case Part.Repeat repeat -> parts.addAll(repeat.parts());
                        case Part.Keyword ignored -> {
                            // a word of the statement
                        }
                        case Part.Sign ignored -> {
                            // a sign of the statement
                        }
                    }
                }
            }
        }
    }

    private static Set<String> codes(Feature feature) {
        return feature.codes().stream().map(DiagnosticCode::code).collect(Collectors.toCollection(HashSet::new));
    }
}
