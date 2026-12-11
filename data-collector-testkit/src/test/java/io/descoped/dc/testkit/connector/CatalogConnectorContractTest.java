package io.descoped.dc.testkit.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.test.connector.CatalogConnector;
import io.descoped.dc.test.connector.CatalogSource;
import io.descoped.dc.testkit.simulator.ScriptedSource;

import java.util.Map;

/**
 * The contract of a connector's run, held by the test connector {@code catalog 1} of data-collector-testutils over its
 * made-up catalog, with a tag from the operator's configuration on every request.
 */
class CatalogConnectorContractTest extends ConnectorContract {

    private CatalogSource catalog;

    @Override
    protected ConnectorProvider provider() {
        return new CatalogConnector();
    }

    @Override
    protected String text() {
        return """
                specification CATALOG "Collect a catalog" {
                  uses api 1, catalog 1
                  topic "catalog"
                  source "https://source.test"

                  catalog books {
                    shelves all {
                      books all
                      pages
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
        return Map.of("spec.catalog.tag", "tag-3f9a1c");
    }
}
