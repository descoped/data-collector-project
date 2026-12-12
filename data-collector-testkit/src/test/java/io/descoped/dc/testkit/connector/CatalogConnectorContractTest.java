package io.descoped.dc.testkit.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.test.connector.CatalogConnector;
import io.descoped.dc.test.connector.CatalogSource;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource;

import java.util.List;
import java.util.Map;

/**
 * The contract of a connector's run, held by the test connector {@code catalog 1} of data-collector-testutils over its
 * made-up catalog, with a tag from the operator's configuration on every request, and two logins: the block's, and
 * another for the pages of the books at a host of the reader's own, each login from an issuer of its own on a host of
 * its own.
 */
class CatalogConnectorContractTest extends ConnectorContract {

    private CatalogSource catalog;
    private List<Login> logins;

    @Override
    protected ConnectorProvider provider() {
        return new CatalogConnector();
    }

    @Override
    protected String text() {
        return """
                specification CATALOG "Collect a catalog" {
                  uses api 1, auth 1, catalog 1
                  topic "catalog"
                  source "https://source.test"

                  auth library oauth {
                    issuer "https://login.test/library"
                    client id "dc-library"
                    client secret "library-secret"
                    grant client credentials
                  }

                  auth reader oauth {
                    issuer "https://reader.test/reader"
                    client id "dc-reader"
                    client secret "reader-secret"
                    grant client credentials
                    for "https://pages.test"
                  }

                  catalog books {
                    auth library
                    shelves all {
                      books all
                      pages with auth reader at "https://pages.test"
                    }
                    files up to 1 MB
                    tag(setting 'catalog.tag')
                  }
                }
                """;
    }

    @Override
    protected void layOut() {
        catalog = new CatalogSource().pageSize(2).shelf("fiction", "Fiction").shelf("history", "History");
        catalog.book("fiction", "dune", 300).book("fiction", "emma", 400).book("fiction", "ulysses", 500);
        catalog.book("history", "spqr", 600).book("history", "gallic-wars", 700);
        // a book the catalog gives again on the page after its own, which the pass writes once
        catalog.again("fiction", "dune");
        logins = List.of(
                new Login("library-secret", "the library's secret", new OAuthIssuer("https://login.test", "/library")
                        .client("dc-library", "the library's secret").tokenPrefix("library-token")),
                new Login("reader-secret", "the reader's secret", new OAuthIssuer("https://reader.test", "/reader")
                        .client("dc-reader", "the reader's secret").tokenPrefix("reader-token")));
    }

    @Override
    protected List<Login> logins() {
        return logins;
    }

    @Override
    protected List<String> origins() {
        return List.of("https://pages.test");
    }

    @Override
    protected ScriptedSource.Answer answer(ScriptedSource.Received request) {
        return catalog.answer(request);
    }

    @Override
    protected void change() {
        catalog.book("fiction", "emma", 410).delete("history", "spqr").shelf("poetry", "Poetry")
                .book("poetry", "odyssey", 800);
    }

    @Override
    protected Map<String, String> settings() {
        return Map.of("data.collector.settings.catalog.tag", "tag-3f9a1c");
    }
}
