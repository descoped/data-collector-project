package io.descoped.dc.core.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.core.language.TestFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.connector.CatalogConnector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * dc's checks of a connector's block, on texts of the test connector {@code catalog 1}: no value reads a secret, a
 * setting or a call only in its hidden slot, directly or through a parameter; the connector's own problems at the
 * place of their line, with a code its words declare, and a broken provider's reported as such; and a connector alone
 * in its specification, with a source.
 */
class ConnectorChecksTest {

    private static final String TEXT = """
            specification CATALOG "Collect a catalog" {
              uses api 1, auth 1, catalog 1
              topic "catalog"
              parameter hidden = secret 'catalog.key'
              parameter configured = setting 'catalog.shelf'
              parameter plain = "fiction"
              source "https://catalog.test"
              auth library oauth {
                issuer "https://login.test/"
                client id "me"
                client certificate "keys"
                grant jwt bearer
              }

              catalog books {
                auth library
                shelves %s {
                  books Dune
                }
                files up to %s MB
                tag(%s)
              }
            }
            """;

    private static final ConnectorProviders CONNECTORS = ConnectorProviders.of(List.of(new CatalogConnector()));

    private static final StepAddress BOOKS = StepAddress.of("books");

    private static Specification model(String shelf, String most, String tag, ConnectorProviders connectors) {
        LanguageFeatures features = TestFeatures.of(connectors);
        ReadResult read = SpecificationReader.read("catalog.dc", TEXT.formatted(shelf, most, tag),
                features.language());
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    private static List<Diagnostic> check(String shelf, String most, String tag) {
        return ConnectorChecks.check(model(shelf, most, tag, CONNECTORS), CONNECTORS);
    }

    @Test
    void theTestConnectorIsAFeatureOfTheLanguage() {
        Feature catalog = TestFeatures.of(CONNECTORS).find(CatalogConnector.NAME).orElseThrow();
        assertEquals(Feature.Kind.CONNECTOR, catalog.kind());
        assertEquals(List.of("api", "auth"), catalog.buildsOn());
        assertEquals("catalog", catalog.words().getFirst().word());
    }

    @Test
    void aTextThatKeepsTheRulesHasNoDiagnostic() {
        assertEquals(List.of(), check("\"fiction\", \"${plain}\"", "100", "setting 'catalog.tag'"));
        // the hidden slot takes a setting or a call through a parameter too
        assertEquals(List.of(), check("all", "100", "\"${configured}\""));
    }

    @Test
    void noValueReadsASecret() {
        List<Diagnostic> diagnostics = check("\"fiction\", \"${hidden}\"", "100", "secret 'catalog.tag'");
        assertEquals(List.of(ConnectorCodes.SECRET, ConnectorCodes.SECRET), codes(diagnostics));
        assertEquals(BOOKS.step("lines", 0).part("shelf").index(1), diagnostics.get(0).address());
        assertEquals("The shelf of the line shelves of the connector books reads a secret, directly or through a"
                + " parameter: a connector's credentials are its login's, which dc applies",
                diagnostics.get(0).message());
        // the hidden slot takes no secret either, written in it
        assertEquals(BOOKS.step("lines", 2).part("tag").index(0), diagnostics.get(1).address());
    }

    @Test
    void aSettingOrACallStandsOnlyInAHiddenSlot() {
        // a string slot is a template: it reads a setting through a parameter
        List<Diagnostic> diagnostics = check("\"${plain}\", \"${configured}\"", "100", "\"t\"");
        assertEquals(List.of(ConnectorCodes.HIDDEN_VALUE), codes(diagnostics));
        assertEquals(BOOKS.step("lines", 0).part("shelf").index(1), diagnostics.getFirst().address());
        assertFalse(diagnostics.getFirst().message().contains("catalog.shelf"), diagnostics.getFirst()::message);
    }

    @Test
    void theConnectorsOwnProblemsAreAtTheirLine() {
        List<Diagnostic> diagnostics = check("all", "1001", "\"t\"");
        assertEquals(List.of(CatalogConnector.OUT_OF_RANGE), codes(diagnostics));
        assertEquals(BOOKS.step("lines", 1), diagnostics.getFirst().address());
        assertEquals("most", diagnostics.getFirst().field());
        assertEquals("The most megabytes of the line files is above 1000", diagnostics.getFirst().message());
    }

    @Test
    void aBrokenProvidersProblemsAreReportedAsSuch() {
        // a code its words do not declare
        assertEquals(List.of(ConnectorCodes.UNKNOWN_CODE), codes(broken(connector -> List.of(new Problem(
                connector.lines().getFirst(), null, "catalog.other", "Other.")))));
        // a line it was not given, though equal to one it was
        assertEquals(List.of(ConnectorCodes.UNKNOWN_LINE), codes(broken(connector -> {
            Line given = connector.lines().getFirst();
            return List.of(new Problem(new Line(given.word(), given.fields(), given.marks(), given.lines()), null,
                    CatalogConnector.OUT_OF_RANGE, "A copy."));
        })));
        // a check that fails, or gives no list: a diagnostic at the function, with the class of the failure alone
        List<Diagnostic> failed = broken(connector -> {
            throw new IllegalArgumentException("the value 'catalog-secret' is wrong");
        });
        assertEquals(List.of(ConnectorCodes.CHECK_FAILED), codes(failed));
        assertEquals(BOOKS, failed.getFirst().address());
        assertEquals("The connector catalog failed to check the function books with"
                + " java.lang.IllegalArgumentException: the provider is broken", failed.getFirst().message());
        assertEquals(List.of(ConnectorCodes.CHECK_FAILED), codes(broken(connector -> null)));
    }

    // a model built in code holds what no text can: dc checks its lines against the connector's words, and its values
    // in every line, whatever its word, so the gate of secrets and settings never hangs on the model coming from a text
    @Test
    void aModelBuiltInCodeIsCheckedLineByLine() {
        Specification model = model("all", "100", "\"t\"", CONNECTORS);
        Connector connector = (Connector) model.functions().get("books");
        Line secret = new Line("shelfs", Map.of("shelf", List.of(new Field.Text(new Secret("catalog.key")))),
                Set.of(), List.of());
        Line setting = new Line("files", Map.of("most", List.of(new Field.Number(1)), "size",
                List.of(new Field.Text(new Setting("catalog.size")))), Set.of("up"), List.of());
        Line nested = new Line("files", Map.of(), Set.of("none"), List.of(new Line("pages", Map.of("x",
                List.of(new Field.Text(new Setting("catalog.page")))), Set.of(), List.of())));
        List<Line> lines = new ArrayList<>(connector.lines());
        lines.addAll(List.of(secret, setting, nested));
        Map<String, io.descoped.dc.api.model.Function> functions = new LinkedHashMap<>(model.functions());
        functions.put("books", new Connector("books", "catalog", connector.login(), lines));
        Specification built = new Specification(model.id(), model.name(), model.uses(), model.topic(),
                model.parameters(), model.source(), model.logins(), functions, model.start());
        int first = connector.lines().size();
        List<Diagnostic> diagnostics = ConnectorChecks.check(built, CONNECTORS);
        assertEquals(List.of(ConnectorCodes.UNKNOWN_WORD, ConnectorCodes.SECRET, ConnectorCodes.UNKNOWN_SLOT,
                ConnectorCodes.HIDDEN_VALUE, ConnectorCodes.NO_BLOCK, ConnectorCodes.HIDDEN_VALUE),
                codes(diagnostics));
        assertEquals(BOOKS.step("lines", first), diagnostics.get(0).address());
        assertEquals(BOOKS.step("lines", first).part("shelf").index(0), diagnostics.get(1).address());
        assertEquals(BOOKS.step("lines", first + 1).part("size"), diagnostics.get(2).address());
        assertEquals(BOOKS.step("lines", first + 1).part("size").index(0), diagnostics.get(3).address());
        assertEquals(BOOKS.step("lines", first + 2), diagnostics.get(4).address());
        assertEquals(BOOKS.step("lines", first + 2).step("lines", 0).part("x").index(0),
                diagnostics.get(5).address());
        for (Diagnostic diagnostic : diagnostics) {
            assertFalse(diagnostic.message().contains("catalog.key") || diagnostic.message().contains("catalog.size")
                    || diagnostic.message().contains("catalog.page"), diagnostic::message);
        }
    }

    // the text, its line pages naming a login for the pages of the books
    private static Specification withPagesLogin(String login) {
        return withPagesLogin(login, "");
    }

    // the text with a login reader, which lists its origins as the lines given say, its line pages naming a login
    private static Specification withPagesLogin(String login, String readerFor) {
        return read(TEXT.formatted("all", "100", "\"t\"").replace("books Dune\n",
                "books Dune\n      pages with auth " + login + " at \"https://pages.test\"\n").replace(
                "  catalog books {", "  auth reader oauth {\n    issuer \"https://login.test/reader\"\n"
                        + "    client id \"reader\"\n    client certificate \"keys\"\n    grant jwt bearer\n"
                        + readerFor + "  }\n\n  catalog books {"));
    }

    @Test
    void aSlotOfTheKindLoginNamesALoginTheSpecificationHas() {
        Specification model = withPagesLogin("library");
        assertEquals(List.of(), ConnectorChecks.check(model, CONNECTORS));
        assertEquals(List.of("library"), ((Connector) model.functions().get("books")).logins());

        List<Diagnostic> unknown = ConnectorChecks.check(withPagesLogin("writer"), CONNECTORS);
        assertEquals(List.of(ConnectorCodes.UNKNOWN_LOGIN), codes(unknown));
        assertEquals(BOOKS.step("lines", 0).step("lines", 1).part("login").index(0), unknown.getFirst().address());
        assertEquals("The login of the line pages of the connector books names the login writer, which the"
                + " specification does not have", unknown.getFirst().message());
    }

    // a login beside the block's own goes only to the origins it lists, so it must list one; the block's own need not
    @Test
    void aLoginBesideTheBlocksOwnListsItsOrigins() {
        Specification listed = withPagesLogin("reader", "    for \"https://pages.test\"\n");
        assertEquals(List.of(), ConnectorChecks.check(listed, CONNECTORS));
        assertEquals(List.of("library", "reader"), ((Connector) listed.functions().get("books")).logins());

        List<Diagnostic> unlisted = ConnectorChecks.check(withPagesLogin("reader", ""), CONNECTORS);
        assertEquals(List.of(ConnectorCodes.LOGIN_ORIGINS), codes(unlisted));
        assertEquals(BOOKS.step("lines", 0).step("lines", 1).part("login").index(0), unlisted.getFirst().address());
        assertEquals("The login of the line pages of the connector books names the login reader, which lists no"
                + " origin with for: a login beside the block's own goes only to the origins it lists, never to the"
                + " source's", unlisted.getFirst().message());
    }

    // a model built in code: a login stands only in a slot of the kind login, which holds a login alone
    @Test
    void aLoginStandsOnlyInASlotOfTheKindLogin() {
        Specification model = withPagesLogin("library");
        Connector connector = (Connector) model.functions().get("books");
        Line shelves = connector.lines().getFirst();
        Line books = new Line("books", Map.of("book", List.of(new Field.Login("library"))), Set.of(), List.of());
        Map<String, List<Field>> fields = new LinkedHashMap<>();
        fields.put("login", List.of(new Field.Name("library")));
        fields.put("origin", shelves.lines().get(1).fields().get("origin"));
        Line pages = new Line("pages", fields, Set.of("with"), List.of());
        List<Line> lines = new ArrayList<>(connector.lines());
        lines.set(0, new Line(shelves.word(), shelves.fields(), shelves.marks(), List.of(books, pages)));
        Map<String, io.descoped.dc.api.model.Function> functions = new LinkedHashMap<>(model.functions());
        functions.put("books", new Connector("books", "catalog", connector.login(), lines));
        Specification built = new Specification(model.id(), model.name(), model.uses(), model.topic(),
                model.parameters(), model.source(), model.logins(), functions, model.start());
        List<Diagnostic> diagnostics = ConnectorChecks.check(built, CONNECTORS);
        assertEquals(List.of(ConnectorCodes.LOGIN_SLOT, ConnectorCodes.LOGIN_SLOT), codes(diagnostics));
        assertEquals(BOOKS.step("lines", 0).step("lines", 0).part("book").index(0), diagnostics.get(0).address());
        assertEquals(BOOKS.step("lines", 0).step("lines", 1).part("login").index(0), diagnostics.get(1).address());
    }

    @Test
    void aConnectorIsTheOneFunctionOfItsSpecificationAndHasASource() {
        String text = TEXT.formatted("all", "100", "\"t\"");
        assertEquals(List.of(), ConnectorChecks.check(read(text), CONNECTORS));

        List<Diagnostic> beside = ConnectorChecks.check(read(text.replace("  catalog books {",
                "  get other \"https://catalog.test/other\" {\n  }\n\n  catalog books {")), CONNECTORS);
        assertEquals(List.of(ConnectorCodes.NOT_ALONE), codes(beside));
        assertEquals(BOOKS, beside.getFirst().address());
        assertTrue(beside.getFirst().isError());

        List<Diagnostic> sourceless = ConnectorChecks.check(read(text.replace("  source \"https://catalog.test\"\n",
                "")), CONNECTORS);
        assertEquals(List.of(ConnectorCodes.NO_SOURCE), codes(sourceless));
    }

    private static Specification read(String text) {
        ReadResult read = SpecificationReader.read("catalog.dc", text, TestFeatures.of(CONNECTORS).language());
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    @Test
    void aConnectorDcDoesNotHaveIsLeftToTheUsesLine() {
        assertEquals(List.of(), ConnectorChecks.check(model("all", "100", "\"t\"", CONNECTORS),
                ConnectorProviders.of(List.of())));
    }

    // the catalog's words, with a check of another's
    private static List<Diagnostic> broken(Function<Connector, List<Problem>> check) {
        CatalogConnector catalog = new CatalogConnector();
        ConnectorProvider provider = new ConnectorProvider() {
            @Override
            public String name() {
                return catalog.name();
            }

            @Override
            public FeatureVersion version() {
                return catalog.version();
            }

            @Override
            public String title() {
                return catalog.title();
            }

            @Override
            public String meaning() {
                return catalog.meaning();
            }

            @Override
            public FeatureGrammar grammar() {
                return catalog.grammar();
            }

            @Override
            public List<Problem> check(Connector connector) {
                return check.apply(connector);
            }

            @Override
            public Walk walk(Connector connector) {
                return catalog.walk(connector);
            }
        };
        ConnectorProviders connectors = ConnectorProviders.of(List.of(provider));
        return ConnectorChecks.check(model("all", "100", "\"t\"", connectors), connectors);
    }

    private static List<String> codes(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::code).toList();
    }
}
