package io.descoped.dc.test.fetch;

import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.testkit.contract.ContractSite;
import io.descoped.dc.testkit.contract.FetcherContract;

import java.util.Map;
import java.util.Optional;

/*
 * The test fetcher files holds to the contract of a fetcher: it answers from the site's folder, without a status,
 * gives its bodies as bytes, is never slow, and sends nothing.
 */
class FilesFetcherContractTest extends FetcherContract {

    @Override
    protected FetcherProvider provider() {
        return new FilesFetcher();
    }

    @Override
    protected Optional<Map<String, Object>> options(Ask ask, ContractSite site) {
        Map<String, Object> root = Map.of(FilesFetcher.ROOT, site.folder().toString());
        return switch (ask) {
            // it reads the folder: a path it has no file for fails
            case PAGE, FAIL -> Optional.of(root);
            // it gives no file, cannot be slow, follows nothing, and makes no request of its own
            case FILE, SLOW, REDIRECT, OWN -> Optional.empty();
        };
    }

    @Override
    protected boolean sendsRequests() {
        return false;
    }

    @Override
    protected boolean makesRequestsOfItsOwn() {
        // it reads files
        return false;
    }
}
