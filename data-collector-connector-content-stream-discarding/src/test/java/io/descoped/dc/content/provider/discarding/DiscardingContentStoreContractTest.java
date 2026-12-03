package io.descoped.dc.content.provider.discarding;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.test.content.ContentStoreContract;
import io.descoped.service.provider.api.ProviderConfigurator;

import java.util.Map;

// the discarding store does what every content store does; it says of itself that it keeps nothing
class DiscardingContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", limits);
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
