package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.test.browser.ScriptedBrowser;
import io.descoped.dc.test.contract.ContractSite;
import io.descoped.dc.test.contract.FetcherContract;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import java.util.Map;
import java.util.Optional;

/**
 * The browser fetcher keeps the contract of a fetcher, through the scripted browser of the tests: it never gives a
 * file, and sends the request to its origin, as a browser does.
 */
class BrowserFetcherContractTest extends FetcherContract {

    private static ScriptedBrowser browser;

    @BeforeAll
    static void startBrowser() {
        browser = ScriptedBrowser.start();
    }

    @AfterAll
    static void stopBrowser() {
        browser.close();
    }

    @Override
    protected FetcherProvider provider() {
        return new BrowserFetcherProvider();
    }

    @Override
    protected Optional<Map<String, Object>> options(Ask ask, ContractSite site) {
        return ask == Ask.FILE ? Optional.empty() : Optional.of(Map.of());
    }

    @Override
    protected boolean sendsRequests() {
        return true;
    }

    @Override
    protected Map<String, String> configuration() {
        return Map.of(BrowserSettings.ENDPOINTS, browser.endpoint().toString());
    }
}
