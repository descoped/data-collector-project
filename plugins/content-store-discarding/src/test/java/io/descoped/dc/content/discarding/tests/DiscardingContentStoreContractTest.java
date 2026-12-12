package io.descoped.dc.content.discarding.tests;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.testkit.contract.ContentStoreContract;

import java.util.Map;

// the discarding store does what every content store does; it says of itself that it keeps nothing
class DiscardingContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        return ContentStoreProvider.open("discarding", limits);
    }

    @Override
    protected boolean keepsContent() {
        return false;
    }

    @Override
    protected boolean keepsPositionsAfterClose() {
        return false;
    }
}
