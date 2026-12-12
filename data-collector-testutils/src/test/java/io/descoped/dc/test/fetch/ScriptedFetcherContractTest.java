package io.descoped.dc.test.fetch;

import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.testkit.contract.ContractSite;
import io.descoped.dc.testkit.contract.FetcherContract;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/*
 * The test fetcher scripted holds to the contract of a fetcher: it answers as its options say, with no status or with
 * one, its body as bytes or in a file, after a delay longer than the timeout, or failing, and sends nothing. Its
 * sessions run no browser and type nothing.
 */
class ScriptedFetcherContractTest extends FetcherContract {

    @Override
    protected FetcherProvider provider() {
        return new ScriptedFetcher();
    }

    @Override
    protected Optional<Map<String, Object>> options(Ask ask, ContractSite site) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("body", new String(ContractSite.PAGE, StandardCharsets.UTF_8));
        options.put("contentType", ContractSite.PAGE_TYPE);
        switch (ask) {
            case PAGE -> {
                // no status
            }
            case FILE -> {
                options.put("file", true);
                options.put("status", "200");
            }
            case SLOW -> options.put("delay", 60_000L);
            case FAIL -> options.put("failures", 1_000L);
            // it answers with the redirect, and follows nothing
            case REDIRECT -> options.put("location", site.otherUrl("/landing").toString());
            case OWN -> {
                // it makes no request of its own, so it answers no page that asks for one
                return Optional.empty();
            }
        }
        return Optional.of(options);
    }

    @Override
    protected boolean sendsRequests() {
        return false;
    }

    @Override
    protected boolean makesRequestsOfItsOwn() {
        // it answers as its options say
        return false;
    }

    @Override
    protected Optional<String> sessionsTypeNothing() {
        return Optional.of("its sessions run no browser, for the tests of how a journey's session ends");
    }
}
