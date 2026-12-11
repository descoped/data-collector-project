package io.descoped.dc.testkit.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.test.connector.CatalogConnector;
import io.descoped.dc.testkit.language.FeatureDocuments;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The contract of a connector's words, held by the test connector {@code catalog 1} of data-collector-testutils,
 * which this module's test resources register as a deployment registers a connector; its documents are fixtures of
 * this module's tests, in {@code src/test/resources/language}.
 */
class CatalogGrammarContractTest extends ConnectorGrammarContract {

    private static final String LOGIN = """
              auth library oauth {
                issuer "https://login.test/"
                client id "me"
                client certificate "keys"
                grant jwt bearer
              }
              auth reader oauth {
                issuer "https://login.test/reader"
                client id "reader"
                client certificate "keys"
                grant jwt bearer
                for "https://pages.test"
              }
            """;

    private static String text(String block, boolean login) {
        return "specification CATALOG \"Collect a catalog\" {\n  uses api 1, " + (login ? "auth 1, " : "")
                + "catalog 1\n  topic \"catalog\"\n  source \"https://catalog.test\"\n" + (login ? LOGIN : "")
                + "\n  catalog books {\n" + block + "  }\n}\n";
    }

    @Override
    protected ConnectorProvider provider() {
        return new CatalogConnector();
    }

    @Override
    protected FeatureDocuments documents() {
        return FeatureDocuments.of(provider()).in(Path.of("src/test/resources/language"));
    }

    @Override
    protected List<String> texts() {
        return List.of(text("""
                    auth library
                    shelves "fiction", "history" {
                      books Dune, "war and peace"
                      pages with auth reader at "https://pages.test"
                    }
                    files up to 100 MB
                    every 1h from start
                    tag(setting 'catalog.tag')
                """, true), text("""
                    shelves all {
                      books all
                    }
                    files none
                    every 15m
                    tag("new")
                    tag("old")
                """, false));
    }

    @Override
    protected Set<String> walkCodes() {
        return Set.of(CatalogConnector.RESET);
    }

    @Override
    protected Map<String, String> refused() {
        return Map.of(CatalogConnector.OUT_OF_RANGE, text("""
                    shelves all {
                    }
                    files up to 1001 MB
                """, false));
    }
}
