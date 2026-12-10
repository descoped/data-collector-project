package io.descoped.dc.core.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.model.FeatureVersion;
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

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * dc's checks of a connector's block, on texts of the test connector {@code catalog 1}: no value reads a secret, a
 * setting or a call only in its hidden slot, directly or through a parameter; the connector's own problems at the
 * place of their line, with a code its words declare, and a broken provider's reported as such; and every connector
 * refused until dc runs one.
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
        // a check that fails, or gives no list
        assertTrue(assertThrows(IllegalStateException.class, () -> broken(connector -> {
            throw new IllegalArgumentException("the value 'secret' is wrong");
        })).getMessage().endsWith("with java.lang.IllegalArgumentException"));
        assertThrows(IllegalStateException.class, () -> broken(connector -> null));
    }

    @Test
    void everyConnectorIsRefusedUntilDcRunsOne() {
        List<Diagnostic> diagnostics = ConnectorChecks.notBuilt(model("all", "100", "\"t\"", CONNECTORS));
        assertEquals(List.of(ConnectorCodes.NOT_BUILT), codes(diagnostics));
        assertEquals(BOOKS, diagnostics.getFirst().address());
        assertTrue(diagnostics.getFirst().isError());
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
        };
        ConnectorProviders connectors = ConnectorProviders.of(List.of(provider));
        return ConnectorChecks.check(model("all", "100", "\"t\"", connectors), connectors);
    }

    private static List<String> codes(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::code).toList();
    }
}
