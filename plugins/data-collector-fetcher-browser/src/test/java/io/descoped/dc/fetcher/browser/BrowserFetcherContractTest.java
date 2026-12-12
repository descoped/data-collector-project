package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.fetcher.browser.simulator.ScriptedBrowser;
import io.descoped.dc.fetcher.browser.simulator.ScriptedChromium;
import io.descoped.dc.testkit.contract.ContractSite;
import io.descoped.dc.testkit.contract.FetcherContract;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import java.util.Map;
import java.util.Optional;

/**
 * The browser fetcher keeps the contract of a fetcher, through the scripted browser of the tests: it never gives a
 * file, and sends the request to its origin, as a browser does; and its sessions keep the contract's point on them,
 * through the scripted Chromium of the tests, which serves the contract's session pages.
 */
class BrowserFetcherContractTest extends FetcherContract {

    private static ScriptedBrowser browser;
    private static ScriptedChromium chromium;

    @BeforeAll
    static void startBrowser() {
        browser = ScriptedBrowser.start();
        chromium = ScriptedChromium.start();
    }

    @AfterAll
    static void stopBrowser() {
        browser.close();
        chromium.close();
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
    protected boolean makesRequestsOfItsOwn() {
        return true;
    }

    @Override
    protected Optional<Map<String, Object>> sessionOptions(ContractSite site) {
        chromium.serve(ScriptedChromium.Page.of(site.url("/session/login").toString(), ContractSite.SESSION_LOGIN)
                        .leaksWhatIsTyped())
                .serve(ScriptedChromium.Page.of(site.url("/session/next").toString(), ContractSite.SESSION_NEXT))
                .serve(ScriptedChromium.Page.of(site.url("/session/issuer").toString(), ContractSite.SESSION_ISSUER)
                        .onClick("#approve", "/session/callback?code=contract-code&state=" + ContractSite.SESSION_STATE));
        return Optional.of(Map.of("engine", "chromium"));
    }

    @Override
    protected Map<String, String> configuration() {
        return Map.of(BrowserSettings.ENDPOINTS, browser.endpoint().toString(),
                BrowserSettings.CHROMIUM_ENDPOINTS, chromium.endpoint().toString(),
                BrowserSettings.CHROMIUM_EGRESS, "http://egress.test:3128");
    }
}
