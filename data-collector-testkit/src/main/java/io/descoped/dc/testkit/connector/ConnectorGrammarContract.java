package io.descoped.dc.testkit.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Part;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.grammar.SlotKind;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.model.PrintResult;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationPrinter;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.testkit.language.FeatureDocuments;
import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of a connector's words: what every connector's tests hold, by extending this class with the hooks it
 * fills, so that every connector behaves the same in the language. It reaches dc through its stable packages only:
 * the embedding API's {@link SpecificationCheck}, the reader, the printer, the formatter and the documents of the
 * language. The connector is on the path of its tests, registered as a deployment registers it, so the language dc
 * has includes it.
 * <p>
 * Its words are accepted beside dc's, and its documents (the JSON document in the form of the schema, the reference
 * and the TextMate grammar) are written from its tables; its texts
 * use every word, option, alternative and taken word, read with no diagnostic, print back to themselves in the
 * formatter's layout, and are checked with no error; each code of its words is given by a text, at a line of the
 * connector, but the codes its walk gives when its source starts a part over ({@link #walkCodes()}); a name the language has is
 * refused as its name; dc's rules on secrets and settings hold in every slot, and a value is in no message and no line
 * it logs; a slot of the kind {@code login} names a login the specification has; a later minor only adds to an earlier one; and it changes no text that does not name it. A connector that
 * cannot meet a point says so through a hook; no test is skipped.
 */
public abstract class ConnectorGrammarContract {

    private static final String SECRET = "connector.secret";
    private static final String HIDDEN_VALUE = "connector.hidden-value";
    private static final String UNKNOWN_LOGIN = "connector.unknown-login";
    private static final ObjectMapper JSON = new ObjectMapper();

    // texts of dc's built-in features, which a connector reads the same with it and without it
    private static final List<String> BUILT_IN = List.of("""
            specification A "a feed" {
              uses api 1, jq 1
              topic "a"
              source "https://source.test"

              feed events "/events?from=${fromId}" {
                start fromId = 0
                items jq '.items[]' key jq '.id' {
                  store event
                }
                next fromId = jq '.next'
              }
            }
            """, """
            specification C "a crawl" {
              uses api 1, crawl 1
              topic "c"
              source "https://www.example.test"

              crawl site "/" {
                within "/"
                follow links to depth 2
              }
            }
            """);

    /**
     * Creates the contract, for a connector's test class to extend.
     */
    protected ConnectorGrammarContract() {
        // the hooks give what the tests need
    }

    /**
     * The connector under test.
     *
     * @return the provider
     */
    protected abstract ConnectorProvider provider();

    /**
     * Texts of specifications that, together, use every word, option, alternative and taken word of the connector's
     * words, each with one function of the connector.
     *
     * @return the texts
     */
    protected abstract List<String> texts();

    /**
     * For each code of the connector's words, a text its own check gives it for.
     *
     * @return the texts, by code
     */
    protected abstract Map<String, String> refused();

    /**
     * The documents of the connector's feature: its JSON document, its reference and its TextMate grammar, each
     * written from its tables, which {@code -Dgolden.update=true} writes.
     *
     * @return the documents: in the module's {@code docs} by default ({@link FeatureDocuments#of(ConnectorProvider)})
     */
    protected FeatureDocuments documents() {
        return FeatureDocuments.of(provider());
    }

    /**
     * The documents of the earlier minors of the connector's major, which its words only add to.
     *
     * @return the files; none by default
     */
    protected List<Path> earlierDocuments() {
        return List.of();
    }

    /**
     * The codes of the connector's words that its walk gives, when its source starts a part over
     * ({@code WalkContext.restarted}), and its check never does: no text is asked of them.
     *
     * @return the codes; none by default
     */
    protected Set<String> walkCodes() {
        return Set.of();
    }

    /**
     * The loggers whose lines are read for a value: every line they log, at every level.
     *
     * @return the names of the loggers; the package of the provider by default
     */
    protected List<String> loggers() {
        return List.of(provider().getClass().getPackageName());
    }

    private Feature feature() {
        Feature feature = SpecificationCheck.language().features().stream()
                .filter(each -> each.name().equals(provider().name())).findFirst().orElse(null);
        assertNotNull(feature, () -> "the language dc has includes the connector " + provider().name()
                + ": it is registered as a deployment registers it");
        return feature;
    }

    private static ReadResult read(String text, Language language) {
        return SpecificationReader.read("connector.dc", text, language);
    }

    private static Specification model(String text) {
        ReadResult read = read(text, SpecificationCheck.language());
        assertEquals(List.of(), read.diagnostics(), text);
        return read.specification();
    }

    private Connector connector(Specification model) {
        List<Connector> connectors = model.functions().values().stream().filter(Connector.class::isInstance)
                .map(Connector.class::cast).filter(each -> each.feature().equals(provider().name())).toList();
        assertEquals(1, connectors.size(), "a specification of the contract has one function of the connector");
        return connectors.getFirst();
    }

    @Test
    void itsGrammarIsAcceptedBesideDcs() {
        Feature feature = feature();
        assertEquals(Feature.Kind.CONNECTOR, feature.kind());
        assertEquals(provider().name(), feature.words().getFirst().word());
        assertTrue(feature.buildsOn().contains("api"), feature.buildsOn()::toString);
        assertEquals(provider().version().major(), feature.version().major());
        assertEquals(provider().version().minor(), feature.version().minor());
    }

    @Test
    void itsDocumentsAreWrittenFromItsTables() {
        documents().assertWritten();
    }

    @Test
    void theTextsUseEveryWord() {
        Map<String, Set<String>> seen = new HashMap<>();
        boolean login = false;
        for (String text : texts()) {
            Connector connector = connector(model(text));
            login |= connector.login() != null;
            lines(connector.lines(), seen);
        }
        FeatureGrammar grammar = provider().grammar();
        List<String> missing = new ArrayList<>();
        for (Word word : grammar.words()) {
            Set<String> used = seen.get(word.word());
            if (used == null) {
                missing.add("the keyword " + word.word());
                continue;
            }
            for (String start : starts(word.follows())) {
                if (!used.contains(start)) {
                    missing.add("the " + start + " of the keyword " + word.word());
                }
            }
        }
        if (!grammar.takes().isEmpty() && !login) {
            missing.add("the login line it takes from auth");
        }
        assertEquals(List.of(), missing, "the specifications use every keyword, option and alternative of the "
                + "connector");
    }

    // the marks and slots each word's lines hold
    private static void lines(List<Line> lines, Map<String, Set<String>> seen) {
        for (Line line : lines) {
            Set<String> used = seen.computeIfAbsent(line.word(), _ -> new HashSet<>());
            used.addAll(line.marks());
            line.fields().keySet().forEach(slot -> used.add("slot " + slot));
            lines(line.lines(), seen);
        }
    }

    // what tells each option and alternative of the parts apart in a line: its first keyword or sign, or the first
    // slot of an alternative that starts with a slot
    private static List<String> starts(List<Part> parts) {
        List<String> starts = new ArrayList<>();
        for (Part part : parts) {
            switch (part) {
                case Part.Option(var inner) -> {
                    starts.add(start(inner));
                    starts.addAll(starts(inner));
                }
                case Part.Choice(var choices) -> {
                    for (List<Part> choice : choices) {
                        starts.add(start(choice));
                        starts.addAll(starts(choice));
                    }
                }
                case Part.Repeat(var inner) -> starts.addAll(starts(inner));
                case Part.Keyword _, Part.Sign _, Part.Slot _, Part.Opens _ -> {
                    // nothing to tell apart
                }
            }
        }
        return starts;
    }

    private static String start(List<Part> parts) {
        return switch (parts.getFirst()) {
            case Part.Keyword(var word) -> word;
            case Part.Sign(var sign) -> sign;
            case Part.Slot(var name, _, _, _) -> "slot " + name;
            case Part.Repeat(var inner) -> start(inner);
            default -> throw new IllegalStateException("an option or alternative that the language refuses");
        };
    }

    @Test
    void eachTextReadsAndPrintsBack() {
        Language language = SpecificationCheck.language();
        for (String text : texts()) {
            Specification model = model(text);
            PrintResult printed = SpecificationPrinter.print(model, language);
            assertEquals(List.of(), printed.diagnostics(), text);
            assertEquals(model, model(printed.text()), printed.text());
            assertEquals(printed.text(), SpecificationFormatter.format("connector.dc", printed.text(), language)
                    .text());
        }
    }

    @Test
    void eachTextIsChecked() {
        for (String text : texts()) {
            List<Diagnostic> diagnostics = SpecificationCheck.of(model(text)).diagnostics();
            assertEquals(List.of(), diagnostics.stream().filter(Diagnostic::isError)
                    .map(Diagnostic::code).toList(), () -> text + ": " + diagnostics);
        }
    }

    @Test
    void everyCodeIsGiven() {
        Set<String> declared = new TreeSet<>(provider().grammar().codes().stream().map(Code::code).toList());
        assertTrue(declared.containsAll(walkCodes()), "the walk's codes are codes of the connector's grammar");
        Set<String> checked = new TreeSet<>(declared);
        checked.removeAll(walkCodes());
        assertEquals(checked, new TreeSet<>(refused().keySet()), "a specification for each code of the connector's"
                + " grammar that its check returns");
        refused().forEach((code, text) -> {
            Specification model = model(text);
            String id = connector(model).id();
            List<Diagnostic> diagnostics = SpecificationCheck.of(model).diagnostics();
            assertTrue(diagnostics.stream().anyMatch(diagnostic -> diagnostic.code().equals(code)
                    && atALineOf(diagnostic.address(), id)),
                    () -> code + ": " + diagnostics);
            for (Problem problem : provider().check(connector(model))) {
                assertTrue(declared.contains(problem.code()), () -> "a code its grammar declares: " + problem.code());
            }
        });
    }

    // an address under a line of the function
    private static boolean atALineOf(StepAddress address, String id) {
        return address != null && address.segments().size() > 1
                && address.segments().getFirst().equals(new StepAddress.Function(id))
                && address.segments().get(1) instanceof StepAddress.Step(var field, _) && field.equals("lines");
    }

    @Test
    void conflictsAreRefused() {
        for (String name : List.of("crawl", "topic", "items", "if", "jq")) {
            ConnectorProvider renamed = new Renamed(provider(), name, grammar -> renamed(grammar, name));
            assertThrows(IllegalStateException.class, () -> SpecificationCheck.language(List.of(renamed)),
                    () -> "the connector named " + name + " is refused");
        }
        String name = provider().name();
        ConnectorProvider unnamedBlock = new Renamed(provider(), name, grammar -> {
            List<io.descoped.dc.api.grammar.Block> blocks = new ArrayList<>(grammar.blocks());
            io.descoped.dc.api.grammar.Block first = blocks.getFirst();
            blocks.set(0, new io.descoped.dc.api.grammar.Block("x" + first.name(), first.noun(), first.meaning(),
                    first.sections(), first.atLeastOne()));
            return new FeatureGrammar(blocks, grammar.words(), grammar.takes(), grammar.codes());
        });
        assertThrows(IllegalStateException.class, () -> SpecificationCheck.language(List.of(unnamedBlock)),
                "a connector whose function's block is not named after it is refused");
        // a second copy of the connector beside the installed one
        assertThrows(IllegalStateException.class, () -> SpecificationCheck.language(List.of(provider())),
                "a second connector of one name is refused");
    }

    // its words under another name: each block named as the connector, or after it, renamed with it
    private FeatureGrammar renamed(FeatureGrammar grammar, String name) {
        String old = provider().name();
        UnaryOperator<String> block = each -> each.equals(old) ? name
                : each.startsWith(old + "-") ? name + each.substring(old.length()) : each;
        return new FeatureGrammar(grammar.blocks().stream().map(each -> new io.descoped.dc.api.grammar.Block(
                block.apply(each.name()), each.noun(), each.meaning(), each.sections(), each.atLeastOne())).toList(),
                grammar.words().stream().map(word -> new Word(word.word(), block.apply(word.in()), word.group(),
                        word.order(), word.follows().stream().map(part -> part instanceof Part.Opens(var opened)
                        ? Part.opens(block.apply(opened)) : part).toList(), word.required(), word.repeats(),
                        word.excludes(), word.byDefault(), word.meaning(), word.codes().stream()
                        .map(code -> code.startsWith(old + ".") ? name + code.substring(old.length()) : code)
                        .toList(), word.since())).toList(),
                grammar.takes().stream().map(taken -> new io.descoped.dc.api.grammar.Taken(taken.word(),
                        block.apply(taken.in()), taken.order())).toList(),
                grammar.codes().stream().map(code -> new Code(name + code.code().substring(old.length()),
                        code.meaning())).toList());
    }

    @Test
    void secretsAndSettingsStayDcs() {
        for (String text : texts()) {
            Specification model = model(text);
            forEachValue(model, (changed, hidden, where) -> {
                List<String> secret = codes(changed.apply(new Secret("contract.secret")));
                assertTrue(secret.contains(SECRET), () -> where + " with a secret: " + secret);
                List<String> setting = codes(changed.apply(new Setting("contract.setting")));
                assertEquals(!hidden, setting.contains(HIDDEN_VALUE), () -> where + " with a setting: " + setting);
            });
        }
    }

    @Test
    void noValueInAMessageOrALog() {
        String value = "contract-" + UUID.randomUUID();
        for (String text : texts()) {
            Specification model = model(text);
            try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
                forEachValue(model, (changed, _, where) -> {
                    Specification written = changed.apply(new Template(value));
                    for (Diagnostic diagnostic : SpecificationCheck.of(written).diagnostics()) {
                        assertFalse(diagnostic.message().contains(value), () -> where + ": " + diagnostic);
                    }
                    for (Problem problem : provider().check(connector(written))) {
                        assertFalse(problem.message().contains(value), () -> where + ": " + problem.message());
                    }
                });
                for (String line : log.lines()) {
                    assertFalse(line.contains(value), () -> "a line the connector logged: " + line);
                }
            }
        }
    }

    // a model with one value of a slot of a text or a value changed, whether that slot is hidden, and where it is
    private interface ValueCase {
        void accept(java.util.function.Function<io.descoped.dc.api.model.Value, Specification> changed,
                    boolean hidden, String where);
    }

    private void forEachValue(Specification model, ValueCase each) {
        Connector connector = connector(model);
        Map<String, Part.Slot> slots = new HashMap<>();
        provider().grammar().words().forEach(word -> slots(word.word(), word.follows(), slots));
        List<int[]> paths = new ArrayList<>();
        walk(connector.lines(), new int[0], paths);
        for (int[] path : paths) {
            Line line = at(connector.lines(), path);
            line.fields().forEach((slot, fields) -> {
                Part.Slot part = slots.get(line.word() + " " + slot);
                if (part == null || part.kind() != SlotKind.STRING && part.kind() != SlotKind.VALUE) {
                    return;
                }
                for (int k = 0; k < fields.size(); k++) {
                    int index = k;
                    each.accept(value -> with(model, connector, changed(connector.lines(), path, 0, slot, index,
                            new Field.Text(value))), part.hidden(), "the " + slot + " of the line " + line.word());
                }
            });
        }
    }

    private static void slots(String word, List<Part> parts, Map<String, Part.Slot> slots) {
        for (Part part : parts) {
            switch (part) {
                case Part.Slot slot -> slots.put(word + " " + slot.name(), slot);
                case Part.Option(var inner) -> slots(word, inner, slots);
                case Part.Repeat(var inner) -> slots(word, inner, slots);
                case Part.Choice(var choices) -> choices.forEach(choice -> slots(word, choice, slots));
                case Part.Keyword _, Part.Sign _, Part.Opens _ -> {
                    // no slot
                }
            }
        }
    }

    private static void walk(List<Line> lines, int[] at, List<int[]> paths) {
        for (int i = 0; i < lines.size(); i++) {
            int[] path = java.util.Arrays.copyOf(at, at.length + 1);
            path[at.length] = i;
            paths.add(path);
            walk(lines.get(i).lines(), path, paths);
        }
    }

    private static Line at(List<Line> lines, int[] path) {
        Line line = lines.get(path[0]);
        for (int i = 1; i < path.length; i++) {
            line = line.lines().get(path[i]);
        }
        return line;
    }

    private static List<Line> changed(List<Line> lines, int[] path, int depth, String slot, int index, Field value) {
        List<Line> copy = new ArrayList<>(lines);
        Line line = lines.get(path[depth]);
        if (depth == path.length - 1) {
            Map<String, List<Field>> fields = new LinkedHashMap<>(line.fields());
            List<Field> values = new ArrayList<>(fields.get(slot));
            values.set(index, value);
            fields.put(slot, values);
            copy.set(path[depth], new Line(line.word(), fields, line.marks(), line.lines()));
        } else {
            copy.set(path[depth], new Line(line.word(), line.fields(), line.marks(),
                    changed(line.lines(), path, depth + 1, slot, index, value)));
        }
        return copy;
    }

    private static Specification with(Specification model, Connector connector, List<Line> lines) {
        Map<String, Function> functions = new LinkedHashMap<>(model.functions());
        functions.put(connector.id(), new Connector(connector.id(), connector.feature(), connector.login(), lines));
        return new Specification(model.id(), model.name(), model.uses(), model.topic(), model.parameters(),
                model.source(), model.logins(), functions, model.start());
    }

    @Test
    void aLoginSlotNamesALoginOfTheSpecification() {
        for (String text : texts()) {
            Specification model = model(text);
            Connector connector = connector(model);
            List<int[]> paths = new ArrayList<>();
            walk(connector.lines(), new int[0], paths);
            for (int[] path : paths) {
                Line line = at(connector.lines(), path);
                line.fields().forEach((slot, fields) -> {
                    for (int k = 0; k < fields.size(); k++) {
                        if (fields.get(k) instanceof Field.Login) {
                            List<String> codes = codes(with(model, connector, changed(connector.lines(), path, 0,
                                    slot, k, new Field.Login("contract-no-such-login"))));
                            assertTrue(codes.contains(UNKNOWN_LOGIN), () -> "the " + slot + " of the line "
                                    + line.word() + " with a login the specification does not have: " + codes);
                        }
                    }
                });
            }
        }
    }

    private static List<String> codes(Specification model) {
        return SpecificationCheck.of(model).diagnostics().stream().map(Diagnostic::code).toList();
    }

    @Test
    void aMinorOnlyAdds() {
        JsonNode current = json(FeatureDocument.json(feature()));
        for (Path earlier : earlierDocuments()) {
            JsonNode before = readJson(earlier);
            assertEquals(current.get("version").asText().split("\\.")[0], before.get("version").asText()
                    .split("\\.")[0], () -> earlier + " is of the connector's major");
            String[] version = before.get("version").asText().split("\\.");
            int minor = version.length > 1 ? Integer.parseInt(version[1]) : 0;
            Map<String, JsonNode> now = words(current);
            Map<String, JsonNode> then = words(before);
            then.forEach((key, word) -> {
                JsonNode kept = now.get(key);
                assertNotNull(kept, () -> "the keyword " + key + " of " + earlier + " is kept");
                assertEquals(word.get("follows"), kept.get("follows"), () -> "the keyword " + key + " keeps its parts");
            });
            now.forEach((key, word) -> {
                if (!then.containsKey(key)) {
                    assertTrue(word.path("since").asInt(0) > minor, () -> "the new keyword " + key + " is added in a"
                            + " later minor version than " + earlier);
                }
            });
        }
    }

    private static Map<String, JsonNode> words(JsonNode document) {
        Map<String, JsonNode> words = new LinkedHashMap<>();
        document.get("words").forEach(word -> words.put(word.get("in").asText() + " " + word.get("word").asText(),
                word));
        return words;
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode readJson(Path file) {
        try {
            return json(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void itChangesNoOtherText() {
        for (String text : BUILT_IN) {
            ReadResult without = read(text, BuiltIn.LANGUAGE);
            ReadResult with = read(text, SpecificationCheck.language());
            assertEquals(List.of(), with.diagnostics(), text);
            assertEquals(without.specification(), with.specification(), text);
        }
    }

    // the connector under another name, or with other words
    private record Renamed(ConnectorProvider provider, String name,
                           UnaryOperator<FeatureGrammar> words) implements ConnectorProvider {

        @Override
        public FeatureVersion version() {
            return provider.version();
        }

        @Override
        public String title() {
            return provider.title();
        }

        @Override
        public String meaning() {
            return provider.meaning();
        }

        @Override
        public FeatureGrammar grammar() {
            return words.apply(provider.grammar());
        }

        @Override
        public Walk walk(Connector connector) {
            return provider.walk(connector);
        }
    }
}
