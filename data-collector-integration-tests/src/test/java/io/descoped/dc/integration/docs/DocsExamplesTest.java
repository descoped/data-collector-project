package io.descoped.dc.integration.docs;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.FormatResult;
import io.descoped.dc.dsl.ParseResult;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.dsl.model.TextPlace;
import io.descoped.dc.dsl.model.TextPlaces;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Every {@code dc} (and {@code dcl}) code block of the documentation, held to the contract of checked examples in the
 * skill {@code data-collector-site} ({@code references/examples-and-figures.md}, <i>Checked examples</i>). The pages
 * are {@code docs/**}{@code /*.md}, {@code plugins/*}{@code /docs/*.md}, {@code collectors/*}{@code /README.md} and
 * {@code site/content/landing/home.md}, read in the language of every feature dc has here, the plug-ins' and the test
 * providers' among them, so this test lives where all of them are installed.
 * <ul>
 *     <li>A whole specification (its first line that is not a comment starts with {@code specification}) reads
 *     without an error, passes {@link SpecificationCheck}, and is in the formatter's layout.</li>
 *     <li>{@code <!-- fragment -->}: its lines parse as lines of a specification. They are put into a short whole text
 *     at the place their first word stands: each block of the language where the word stands
 *     ({@link Language#word(String, String)}) has a context, the lines that open it, and the fragment passes when it
 *     parses in one of them. {@code <!-- fragment: in <block> -->} names the block, for lines whose first word stands
 *     in more than one place and parses in a wrong one. A first word that stands in no block of a context fails.</li>
 *     <li>{@code <!-- mistake: code[, code] -->}: reading the block, and checking it when it reads, gives exactly those
 *     codes.</li>
 *     <li>{@code <!-- layout: before -->}: the block reads without an error; its layout is not checked.</li>
 *     <li>{@code <!-- unchecked: reason -->}: a text in a language this module cannot have, such as the plug-in
 *     template's {@code lines 1}; its test is skipped with the reason, so it is listed and counted.</li>
 *     <li>A block inside a {@code <!-- generated ... -->} region is left to {@code LanguageDocumentsTest} and the
 *     plug-ins' documents tests. A block of none of these kinds fails: it is marked, or a whole specification.</li>
 * </ul>
 * Each failure names the page, the line of the block's fence and the diagnostics; a diagnostic's line is the page's.
 * No block is skipped but by its {@code unchecked} marker: one that cannot be held fails until it is marked as what it
 * is.
 */
class DocsExamplesTest {

    private static final String FENCE_OPENER = "^(\\s*)(`{3,}|~{3,})\\s*(\\S*).*$";
    private static final Pattern OPENER = Pattern.compile(FENCE_OPENER);
    private static final Pattern MARKER = Pattern.compile("^<!--\\s*(.*?)\\s*-->$");
    private static final Pattern MISTAKE = Pattern.compile("^mistake:\\s*(.+)$");
    private static final Pattern UNCHECKED = Pattern.compile("^unchecked:\\s*(.+)$");
    private static final Pattern FRAGMENT_IN = Pattern.compile("^fragment:\\s*in\\s+(\\S+)$");
    private static final Pattern FIRST_WORD = Pattern.compile("^([A-Za-z][A-Za-z0-9-]*)");
    // docs/*.md beside docs/**/*.md: a glob's **/ needs a folder
    private static final List<String> PAGES = List.of("docs/*.md", "docs/**/*.md", "plugins/*/docs/*.md",
            "collectors/*/README.md", "site/content/landing/home.md");
    // the texts the examples run, which the guides show and take their output from
    private static final String EXAMPLES = "examples/compose";
    private static final String SPECIFICATION = "specification";
    // deep enough for every page of docs, and short of a plug-in's or a collector's sources and target
    private static final int DEPTH = 4;
    private static final String SOURCE = "source \"https://api.example.com\" {";
    private static final String GET = "get fragment \"/fragment\" {";
    private static final String LAST_FUNCTION = "get fragmentEnd \"/fragment\" {\nstore page\n}\n";

    // the lines that open each block of the built-in features, outermost first, inside the specification's header
    private static final Map<String, List<String>> CONTEXTS = contexts();

    private static Map<String, List<String>> contexts() {
        Map<String, List<String>> contexts = new LinkedHashMap<>();
        contexts.put(CoreFeature.SPECIFICATION, List.of());
        contexts.put("source", List.of(SOURCE));
        contexts.put("limits", List.of(SOURCE, "limits {"));
        contexts.put("budget", List.of(SOURCE, "limits {", "budget 100 per 1m {"));
        contexts.put("request", List.of(GET));
        contexts.put("feed", List.of("feed fragment \"/fragment\" {"));
        contexts.put("items", List.of(GET, "items jq '.[]' {"));
        contexts.put("each", List.of(GET, "each jq '.[]' {"));
        contexts.put("with", List.of(GET, "items jq '.[]' {", "store fragment with {"));
        contexts.put("auth", List.of("auth fragment {"));
        contexts.put("auth-request", List.of("auth fragment {", "post \"/fragment\" {"));
        contexts.put("oauth", List.of("auth fragment oauth {"));
        contexts.put("auth-from", List.of("auth fragment from journey {"));
        contexts.put("crawl", List.of("crawl fragment \"/\" {"));
        contexts.put("journey", List.of("journey fragment {"));
        contexts.put("journey-request", List.of("journey fragment {", "get \"/fragment\" {"));
        return contexts;
    }

    // a line of each word a block must have (Word#required, Block#atLeastOne), by the block and the word, which the
    // context adds where a fragment lacks it
    private static final Map<String, String> FILLERS = fillers();

    private static Map<String, String> fillers() {
        Map<String, String> fillers = new LinkedHashMap<>();
        fillers.put("feed start", "start fragment = 1");
        fillers.put("feed next", "next fragment = 2");
        fillers.put("crawl within", "within \"/\"");
        fillers.put("crawl follow", "follow links to depth 1");
        return fillers;
    }

    /**
     * Holds every block of the pages, one test each, named by its page, its line and its kind.
     *
     * @return the tests
     */
    @TestFactory
    Stream<DynamicTest> eachBlockOfTheDocsIsHeld() {
        Path root = root();
        Language language = SpecificationCheck.language();
        return blocks(root).stream().map(block -> DynamicTest.dynamicTest(block.name(), () -> hold(block, language)));
    }

    /**
     * Holds every specification of the compose examples as a whole text of a page is held: it reads, passes dc's
     * check and is in the formatter's layout. The guides show these texts byte for byte and their runs' output.
     *
     * @return the tests, one for each file
     */
    @TestFactory
    Stream<DynamicTest> eachSpecificationOfTheExamplesIsHeld() {
        Path root = root();
        Language language = SpecificationCheck.language();
        List<Path> files;
        try (Stream<Path> found = Files.walk(root.resolve(EXAMPLES), 2)) {
            files = found.filter(path -> path.toString().endsWith(".dc")).map(root::relativize).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("the examples under " + EXAMPLES + " cannot be listed", e);
        }
        assertFalse(files.isEmpty(), "no specification under " + EXAMPLES);
        return files.stream().map(file -> DynamicTest.dynamicTest(file.toString(), () -> {
            String name = file.toString().replace('\\', '/');
            String text = Files.readString(root.resolve(file));
            holdWhole(block(name, 1, text, List.of()), language);
        }));
    }

    /**
     * The pages hold blocks of every kind, so a change to how they are found that finds none fails rather than holds
     * nothing.
     */
    @Test
    void thePagesHoldBlocksOfEveryKind() {
        Map<Kind, Long> counts = blocks(root()).stream()
                .collect(Collectors.groupingBy(DocBlock::kind, TreeMap::new, Collectors.counting()));
        for (Kind kind : List.of(Kind.WHOLE, Kind.FRAGMENT, Kind.MISTAKE, Kind.LAYOUT_BEFORE)) {
            assertFalse(counts.getOrDefault(kind, 0L) == 0L, () -> "no block of the kind " + kind + ": " + counts);
        }
    }

    private static void hold(DocBlock block, Language language) {
        switch (block.kind()) {
            case WHOLE -> holdWhole(block, language);
            case LAYOUT_BEFORE -> holdReads(block, language);
            case MISTAKE -> holdMistake(block, language);
            case FRAGMENT -> holdFragment(block, language);
            case UNCHECKED -> Assumptions.abort(block.name() + " is not checked: " + block.note());
            case UNMARKED -> fail(block.name() + ": a dc block that is not a whole specification (its first line that"
                    + " is not a comment starts with specification) is marked <!-- fragment -->, <!-- mistake: code"
                    + " -->, <!-- layout: before --> or <!-- unchecked: reason -->");
        }
    }

    private static void holdWhole(DocBlock block, Language language) {
        ReadResult read = holdReads(block, language);
        SpecificationCheck check = SpecificationCheck.of(read.specification());
        if (check.hasErrors()) {
            fail(block.name() + " does not pass dc's check:\n" + shown(block, check.diagnostics(), read.places()));
        }
        FormatResult formatted = SpecificationFormatter.format(block.page(), block.text(), language);
        assertEquals(List.of(), formatted.diagnostics(), () -> block.name() + " does not format");
        assertEquals(block.text(), formatted.text(), () -> block.name() + " is not in the formatter's layout");
    }

    private static ReadResult holdReads(DocBlock block, Language language) {
        ReadResult read = SpecificationReader.read(block.page(), block.text(), language);
        if (read.hasErrors()) {
            fail(block.name() + " does not read:\n" + shown(block, read.diagnostics(), read.places()));
        }
        return read;
    }

    private static void holdMistake(DocBlock block, Language language) {
        ReadResult read = SpecificationReader.read(block.page(), block.text(), language);
        List<Diagnostic> diagnostics = new ArrayList<>(read.diagnostics());
        if (!read.hasErrors()) {
            diagnostics.addAll(SpecificationCheck.of(read.specification()).diagnostics());
        }
        Set<String> codes = diagnostics.stream().map(Diagnostic::code)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        assertEquals(block.codes(), codes, () -> block.name() + " gives other codes than its marker names:\n"
                + shown(block, diagnostics, read.places()));
    }

    private static void holdFragment(DocBlock block, Language language) {
        String first = firstWord(block.text());
        Map<String, List<String>> contexts = contexts(language);
        List<String> places = new ArrayList<>();
        if (block.note() != null) {
            places.add(block.note());
        } else if (first.equals("uses")) {
            places.add(CoreFeature.SPECIFICATION);
        } else {
            for (String in : contexts.keySet()) {
                if (language.word(in, first) != null) {
                    places.add(in);
                }
            }
        }
        if (places.isEmpty()) {
            fail(block.name() + ": the first word of the fragment, " + first + ", stands in no block this test has a"
                    + " context for: give the block a context here, or the fragment its place with"
                    + " <!-- fragment: in <block> -->");
        }
        StringBuilder failures = new StringBuilder();
        for (String in : places) {
            List<String> opening = contexts.get(in);
            if (opening == null) {
                failures.append("no context for the block ").append(in).append('\n');
                continue;
            }
            String lines = filled(language, in, block.text());
            String text = wrapped(language, opening, lines, first.equals("uses"));
            ParseResult parsed = SpecificationParser.parse(block.page(), text, language);
            if (!parsed.hasErrors()) {
                return;
            }
            failures.append("in ").append(in).append(":\n").append(text);
            for (SyntaxDiagnostic diagnostic : parsed.diagnostics()) {
                failures.append("  ").append(diagnostic.span().line()).append(':').append(diagnostic.span().column())
                        .append(' ').append(diagnostic.code()).append(": ").append(diagnostic.message())
                        .append('\n');
            }
        }
        fail(block.name() + ": the fragment parses in no place its first word " + first + " stands (lines of the"
                + " text below):\n" + failures);
    }

    // the fragment with the lines its block must have and it lacks, each before the first line of a later section,
    // so that the fragment's lines keep their order
    private static String filled(Language language, String in, String fragment) {
        if (in.equals(CoreFeature.SPECIFICATION)) {
            return fragment;
        }
        List<String> lines = new ArrayList<>(List.of(fragment.split("\n", -1)));
        for (Word needed : needed(language, in, Set.copyOf(topWords(lines).values()))) {
            String filler = FILLERS.get(in + " " + needed.word());
            if (filler == null) {
                throw new IllegalStateException("the block " + in + " must have " + needed.word()
                        + ", for which this test has no line: add one to FILLERS");
            }
            int at = lines.size() - 1;
            for (Map.Entry<Integer, String> line : topWords(lines).entrySet()) {
                Word word = language.word(in, line.getValue());
                if (word != null && word.order() > needed.order()) {
                    at = line.getKey();
                    break;
                }
            }
            lines.add(at, filler);
        }
        return String.join("\n", lines);
    }

    // the words a block must have that the fragment's own lines do not: each required word, and the first word of the
    // group it has one of at least that this test has a line for, when the fragment has none of the group
    private static List<Word> needed(Language language, String in, Set<String> present) {
        List<Word> needed = new ArrayList<>();
        for (Word word : language.words(in)) {
            if (word.required() && !present.contains(word.word())) {
                needed.add(word);
            }
        }
        Block block = language.block(in);
        String group = block == null ? null : block.atLeastOne();
        if (group != null && present.stream().map(word -> language.word(in, word))
                .noneMatch(word -> word != null && group.equals(word.group()))) {
            language.words(in).stream()
                    .filter(word -> group.equals(word.group()) && FILLERS.containsKey(in + " " + word.word()))
                    .findFirst().ifPresent(needed::add);
        }
        return needed;
    }

    // the first word of each line of the fragment's own level, by the line's index, in order
    private static Map<Integer, String> topWords(List<String> lines) {
        Map<Integer, String> words = new TreeMap<>();
        int depth = 0;
        for (int i = 0; i < lines.size(); i++) {
            String stripped = lines.get(i).strip();
            if (stripped.startsWith("}")) {
                depth--;
            }
            if (depth == 0 && !stripped.isEmpty() && !stripped.startsWith("//")) {
                Matcher word = FIRST_WORD.matcher(stripped);
                if (word.find()) {
                    words.put(i, word.group(1));
                }
            }
            if (stripped.endsWith("{")) {
                depth++;
            }
        }
        return words;
    }

    // the contexts of the built-in blocks, and of each connector's own block: the connector's line that opens it
    private static Map<String, List<String>> contexts(Language language) {
        Map<String, List<String>> contexts = new LinkedHashMap<>(CONTEXTS);
        for (Feature feature : language.features()) {
            if (feature.kind() == Feature.Kind.CONNECTOR) {
                for (Block block : feature.blocks()) {
                    if (block.name().equals(feature.name())) {
                        contexts.put(block.name(), List.of(feature.name() + " fragment {"));
                    }
                }
            }
        }
        return contexts;
    }

    // the fragment inside a whole text: the header (uses every feature, so any word may stand), the lines that open
    // its place, the fragment, and the closing braces
    private static String wrapped(Language language, List<String> opening, String fragment, boolean ownUses) {
        StringBuilder text = new StringBuilder("specification Fragment \"A fragment of the docs\" {\n");
        if (!ownUses) {
            text.append("uses ").append(language.features().stream()
                    .filter(feature -> feature.kind() != Feature.Kind.CORE)
                    .map(feature -> feature.name() + " " + feature.version().written())
                    .collect(Collectors.joining(", "))).append('\n');
            text.append("topic \"fragment\"\n");
        }
        for (String line : opening) {
            text.append(line).append('\n');
        }
        text.append(fragment);
        text.append("}\n".repeat(opening.size()));
        // a specification has a function, which a fragment of its header lacks; after the functions it may have
        text.append(LAST_FUNCTION).append("}\n");
        return text.toString();
    }

    private static String firstWord(String text) {
        for (String line : text.split("\n")) {
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("//")) {
                continue;
            }
            Matcher word = FIRST_WORD.matcher(stripped);
            return word.find() ? word.group(1) : stripped;
        }
        return "";
    }

    // each diagnostic with its line on the page: its place, or the place of the step it is about
    private static String shown(DocBlock block, List<Diagnostic> diagnostics, TextPlaces places) {
        StringBuilder shown = new StringBuilder();
        for (Diagnostic diagnostic : diagnostics) {
            shown.append("  ").append(diagnostic.severity()).append(' ').append(diagnostic.code());
            Diagnostic.Place place = diagnostic.place();
            if (place == null && diagnostic.address() != null) {
                place = places.find(diagnostic.address()).map(TextPlace::place).orElse(null);
            }
            if (place != null) {
                shown.append(" at ").append(block.page()).append(':').append(block.fence() + place.line())
                        .append(':').append(place.column());
            }
            if (diagnostic.address() != null) {
                shown.append(" (").append(diagnostic.address()).append(')');
            }
            shown.append(": ").append(diagnostic.message()).append('\n');
        }
        return shown.toString();
    }

    // the repository: the first directory above the working directory that holds the Maven wrapper's properties
    private static Path root() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(".mvn/wrapper/maven-wrapper.properties"))) {
                return dir;
            }
        }
        throw new IllegalStateException("the repository is not found above " + Path.of("").toAbsolutePath());
    }

    private static List<DocBlock> blocks(Path root) {
        List<PathMatcher> matchers = PAGES.stream()
                .map(glob -> FileSystems.getDefault().getPathMatcher("glob:" + glob)).toList();
        List<Path> pages = new ArrayList<>();
        for (String top : List.of("docs", "plugins", "collectors", "site/content")) {
            try (Stream<Path> files = Files.walk(root.resolve(top), DEPTH)) {
                files.filter(Files::isRegularFile).map(root::relativize)
                        .filter(path -> matchers.stream().anyMatch(matcher -> matcher.matches(path)))
                        .forEach(pages::add);
            } catch (IOException e) {
                throw new UncheckedIOException("the pages under " + top + " cannot be listed", e);
            }
        }
        pages.sort(null);
        List<DocBlock> blocks = new ArrayList<>();
        for (Path page : pages) {
            try {
                blocks.addAll(blocks(page.toString().replace('\\', '/'), Files.readAllLines(root.resolve(page))));
            } catch (IOException e) {
                throw new UncheckedIOException("the page " + page + " cannot be read", e);
            }
        }
        return blocks;
    }

    private static List<DocBlock> blocks(String page, List<String> lines) {
        List<DocBlock> blocks = new ArrayList<>();
        boolean generated = false;
        for (int i = 0; i < lines.size(); i++) {
            String stripped = lines.get(i).strip();
            if (stripped.startsWith("<!-- generated")) {
                generated = true;
            } else if (stripped.startsWith("<!-- end generated") || stripped.startsWith("<!-- /generated")) {
                generated = false;
            }
            Matcher opener = OPENER.matcher(lines.get(i));
            if (!opener.matches()) {
                continue;
            }
            String indent = opener.group(1);
            String fence = opener.group(2);
            String lang = opener.group(3);
            int end = i + 1;
            while (end < lines.size() && !closes(lines.get(end), fence)) {
                end++;
            }
            if (!generated && (lang.equals("dc") || lang.equals("dcl"))) {
                StringBuilder text = new StringBuilder();
                for (String line : lines.subList(i + 1, Math.min(end, lines.size()))) {
                    text.append(line.startsWith(indent) ? line.substring(indent.length()) : line.strip())
                            .append('\n');
                }
                blocks.add(block(page, i + 1, text.toString(), markers(lines, i)));
            }
            i = end;
        }
        return blocks;
    }

    private static boolean closes(String line, String fence) {
        String stripped = line.strip();
        return stripped.startsWith(fence) && stripped.chars().allMatch(c -> c == fence.charAt(0));
    }

    // the HTML comments on the lines right before a fence, blank lines between them allowed
    private static List<String> markers(List<String> lines, int fence) {
        List<String> markers = new ArrayList<>();
        for (int i = fence - 1; i >= 0; i--) {
            String stripped = lines.get(i).strip();
            if (stripped.isEmpty()) {
                continue;
            }
            Matcher marker = MARKER.matcher(stripped);
            if (!marker.matches()) {
                break;
            }
            markers.add(marker.group(1));
        }
        return markers;
    }

    private static DocBlock block(String page, int fence, String text, List<String> markers) {
        for (String marker : markers) {
            Matcher mistake = MISTAKE.matcher(marker);
            if (mistake.matches()) {
                Set<String> codes = new LinkedHashSet<>();
                for (String code : mistake.group(1).split(",")) {
                    codes.add(code.strip());
                }
                return new DocBlock(page, fence, text, Kind.MISTAKE, codes, null);
            }
            if (marker.equals("fragment")) {
                return new DocBlock(page, fence, text, Kind.FRAGMENT, Set.of(), null);
            }
            Matcher in = FRAGMENT_IN.matcher(marker);
            if (in.matches()) {
                return new DocBlock(page, fence, text, Kind.FRAGMENT, Set.of(), in.group(1));
            }
            if (marker.equals("layout: before")) {
                return new DocBlock(page, fence, text, Kind.LAYOUT_BEFORE, Set.of(), null);
            }
            Matcher unchecked = UNCHECKED.matcher(marker);
            if (unchecked.matches()) {
                return new DocBlock(page, fence, text, Kind.UNCHECKED, Set.of(), unchecked.group(1));
            }
        }
        Kind kind = firstLine(text).startsWith(SPECIFICATION) ? Kind.WHOLE : Kind.UNMARKED;
        return new DocBlock(page, fence, text, kind, Set.of(), null);
    }

    private static String firstLine(String text) {
        for (String line : text.split("\n")) {
            String stripped = line.strip();
            if (!stripped.isEmpty() && !stripped.startsWith("//")) {
                return stripped;
            }
        }
        return "";
    }

    // what a block is held to
    private enum Kind {
        WHOLE, FRAGMENT, MISTAKE, LAYOUT_BEFORE, UNCHECKED, UNMARKED
    }


    /*
     * A dc block of a page: the page, the line of its opening fence, its text (its fence's indent taken off), its
     * kind, the codes its mistake marker names, and its note: the block its fragment marker names, or why it is not
     * checked.
     */
    private record DocBlock(String page, int fence, String text, Kind kind, Set<String> codes, String note) {

        String name() {
            return page + ":" + fence + " " + kind.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }
    }
}
