package io.descoped.dc.dsl.model;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.SpecificationFormatter;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The function of a connector as a text writes it, read by the connector's tables: every line into a tree of values
 * with its place, the model printed back by the tables reads back as itself, and what the tables cannot write is
 * reported ({@link PrintCodes#NOT_IN_GRAMMAR}).
 */
class ConnectorTextTest {

    private static final String TEXT = """
            specification CATALOG "Collect a catalog" {
              uses api 1, auth 1, catalog 1
              topic "catalog"
              auth library oauth {
                issuer "https://login.example.org/"
                client id "me"
                client certificate "keys"
                grant jwt bearer
              }

              catalog books {
                auth library
                shelves "fiction", "history" {
                  books "Dune", war-and-peace
                  pages
                }
                shelves all {
                }
                files up to 100 MB
                every 1h from start
                tag(setting 'catalog.tag')
              }
            }
            """;

    private static final StepAddress BOOKS = StepAddress.of("books");

    private static Connector connector(Specification specification) {
        return (Connector) specification.functions().get("books");
    }

    private static ReadResult read(String text) {
        return SpecificationReader.read("catalog.dc", text, Catalog.LANGUAGE);
    }

    @Test
    void theFunctionOfAConnectorIsReadIntoATreeOfValues() {
        ReadResult result = read(TEXT);
        assertEquals(List.of(), result.diagnostics());
        Line fiction = new Line("shelves", Map.of("shelf", List.of(new Field.Text(new Template("fiction")),
                new Field.Text(new Template("history")))), Set.of(), List.of(
                new Line("books", Map.of("book", List.of(new Field.Name("Dune"), new Field.Name("war-and-peace"))),
                        Set.of(), List.of()),
                new Line("pages", Map.of(), Set.of(), List.of())));
        Line all = new Line("shelves", Map.of(), Set.of("all"), List.of());
        Line files = new Line("files", Map.of("most", List.of(new Field.Number(100))), Set.of("up"), List.of());
        Line every = new Line("every", ordered("period", new Field.Time(Duration.ofHours(1)), "start",
                new Field.Name("start")), Set.of("from"), List.of());
        Line tag = new Line("tag", Map.of("tag", List.of(new Field.Text(new Setting("catalog.tag")))), Set.of(),
                List.of());
        assertEquals(new Connector("books", "catalog", "library", List.of(fiction, all, files, every, tag)),
                connector(result.specification()));
    }

    @Test
    void eachLineAndFieldHasItsPlace() {
        ReadResult result = read(TEXT);
        assertEquals("library", find(result, BOOKS.part("login")));
        assertTrue(find(result, BOOKS.step("lines", 0)).startsWith("shelves \"fiction\""));
        assertEquals("\"history\"", find(result, BOOKS.step("lines", 0).part("shelf").index(1)));
        assertEquals("books \"Dune\", war-and-peace", find(result, BOOKS.step("lines", 0).step("lines", 0)));
        assertEquals("war-and-peace", find(result, BOOKS.step("lines", 0).step("lines", 0).part("book").index(1)));
        assertEquals("1h", find(result, BOOKS.step("lines", 3).part("period").index(0)));
        assertEquals("setting 'catalog.tag'", find(result, BOOKS.step("lines", 4).part("tag").index(0)));
    }

    @Test
    void theModelPrintsByTheTablesAndReadsBackAsItself() {
        Specification model = read(TEXT).specification();
        PrintResult printed = SpecificationPrinter.print(model, Catalog.LANGUAGE);
        assertEquals(List.of(), printed.diagnostics());
        // a data name that is a name is written as a name
        assertEquals(TEXT.replace("books \"Dune\"", "books Dune"), printed.text());
        assertEquals(printed.text(), SpecificationFormatter.format("p.dc", printed.text(), Catalog.LANGUAGE).text());
        assertEquals(model, read(printed.text()).specification());
    }

    @Test
    void whatTheTablesCannotWriteIsReported() {
        Specification model = read(TEXT).specification();
        assertNotInGrammar(model, lines -> List.of(new Line("shelfs", Map.of(), Set.of(), List.of())),
                "the line shelfs is not a keyword of the catalog");
        assertNotInGrammar(model, lines -> List.of(lines.get(2)),
                "the catalog has no line of the group shelves, which it must have one of");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), new Line("files", Map.of(), Set.of(), List.of())),
                "the line files has none of none, up, one of which it must have");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), new Line("files", Map.of(), Set.of("up"),
                List.of())), "the most megabytes of the line files is missing");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), new Line("files",
                Map.of("most", List.of(new Field.Name("many"))), Set.of("up"), List.of())), "contains a name");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), new Line("files",
                Map.of("most", List.of(new Field.Number(1)), "least", List.of(new Field.Number(0))), Set.of("up"),
                List.of())), "has a field least, which is no slot of it");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), new Line("files", Map.of(), Set.of("none", "all"),
                List.of())), "has the mark all, which starts no option or alternative it declares");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), lines.get(2), lines.get(2)),
                "appears twice in the catalog");
        assertNotInGrammar(model, lines -> List.of(lines.get(2), lines.get(0)),
                "appears after a line of a later section");
        assertNotInGrammar(model, lines -> List.of(lines.get(0), new Line("files", Map.of(), Set.of("none"),
                List.of(lines.get(0)))), "has lines of a block, and opens none");
        Map<String, io.descoped.dc.api.model.Function> functions = new LinkedHashMap<>(model.functions());
        functions.put("books", new Connector("books", "shop", null, connector(model).lines()));
        assertCodes(PrintCodes.NOT_IN_GRAMMAR, "the language has no connector shop",
                SpecificationPrinter.print(with(model, functions), Catalog.LANGUAGE).diagnostics());
    }

    private static final String TWO_LOGINS = """
            specification CATALOG "Collect a catalog" {
              uses api 1, auth 1, catalog 1
              topic "catalog"
              auth library oauth {
                issuer "https://login.example.org/"
                client id "me"
                client certificate "keys"
                grant jwt bearer
              }
              auth reader oauth {
                issuer "https://reader.example.org/"
                client id "me"
                client certificate "keys"
                grant jwt bearer
              }

              catalog books {
                auth library
                shelves all {
                  pages with auth reader
                }
              }
            }
            """;

    @Test
    void aBlockWithTwoLoginsReadsAndPrintsBackAsItself() {
        ReadResult result = read(TWO_LOGINS);
        assertEquals(List.of(), result.diagnostics());
        Connector connector = connector(result.specification());
        assertEquals("library", connector.login());
        assertEquals(List.of("library", "reader"), connector.logins());
        Line pages = connector.lines().getFirst().lines().getFirst();
        assertEquals(new Line("pages", Map.of("login", List.of(new Field.Login("reader"))), Set.of("with"),
                List.of()), pages);
        assertEquals("reader", pages.login("login"));
        assertEquals("reader", result.places().find(BOOKS.step("lines", 0).step("lines", 0).part("login").index(0))
                .map(place -> TWO_LOGINS.substring(place.start(), place.end())).orElseThrow());

        PrintResult printed = SpecificationPrinter.print(result.specification(), Catalog.LANGUAGE);
        assertEquals(List.of(), printed.diagnostics());
        assertEquals(TWO_LOGINS, printed.text());
        assertEquals(result.specification(), read(printed.text()).specification());

        // a login in a slot is a word of auth: the uses line names it
        Specification model = result.specification();
        Map<String, io.descoped.dc.api.model.FeatureVersion> uses = new LinkedHashMap<>(model.uses());
        uses.remove("auth");
        Map<String, io.descoped.dc.api.model.Function> functions = new LinkedHashMap<>(model.functions());
        functions.put("books", new Connector("books", "catalog", null, connector.lines()));
        Specification without = new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(),
                model.source(), List.of(), functions, model.start());
        assertCodes(PrintCodes.NOT_IN_USES, "the model uses the feature auth",
                SpecificationPrinter.print(without, Catalog.LANGUAGE).diagnostics());
        // a slot of the kind login holds a login, and a login stands only there
        assertNotInGrammar(model, lines -> List.of(new Line("shelves", Map.of(), Set.of("all"), List.of(
                new Line("pages", Map.of("login", List.of(new Field.Name("reader"))), Set.of("with"), List.of())))),
                "contains a name, and the slot takes a login");
    }

    @Test
    void aConnectorTheUsesLineDoesNotNameIsReported() {
        Specification model = read(TEXT).specification();
        Map<String, io.descoped.dc.api.model.FeatureVersion> uses = new LinkedHashMap<>(model.uses());
        uses.remove("catalog");
        Specification without = new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(),
                model.source(), model.logins(), model.functions(), model.start());
        assertCodes(PrintCodes.NOT_IN_USES, "the model uses the feature catalog",
                SpecificationPrinter.print(without, Catalog.LANGUAGE).diagnostics());
    }

    private static void assertNotInGrammar(Specification model, UnaryOperator<List<Line>> change, String message) {
        Connector connector = connector(model);
        Map<String, io.descoped.dc.api.model.Function> functions = new LinkedHashMap<>(model.functions());
        functions.put("books", new Connector("books", "catalog", connector.login(),
                change.apply(connector.lines())));
        assertCodes(PrintCodes.NOT_IN_GRAMMAR, message,
                SpecificationPrinter.print(with(model, functions), Catalog.LANGUAGE).diagnostics());
    }

    private static void assertCodes(String code, String message, List<Diagnostic> diagnostics) {
        assertTrue(diagnostics.stream().anyMatch(diagnostic -> diagnostic.code().equals(code)
                && diagnostic.message().contains(message)), () -> message + ": " + diagnostics);
        assertTrue(diagnostics.stream().allMatch(diagnostic -> diagnostic.code().equals(code)), diagnostics::toString);
    }

    private static Specification with(Specification model, Map<String, io.descoped.dc.api.model.Function> functions) {
        return new Specification(model.id(), model.name(), model.uses(), model.topic(), model.parameters(),
                model.source(), model.logins(), functions, model.start());
    }

    private static Map<String, List<Field>> ordered(String slot, Field field, String other, Field second) {
        Map<String, List<Field>> fields = new LinkedHashMap<>();
        fields.put(slot, List.of(field));
        fields.put(other, List.of(second));
        return fields;
    }

    private static String find(ReadResult result, StepAddress address) {
        return result.places().find(address).map(place -> TEXT.substring(place.start(), place.end()))
                .orElseThrow(() -> new AssertionError("no place for " + address));
    }
}
