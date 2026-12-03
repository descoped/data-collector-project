package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.test.content.ContentStoreContract;
import io.descoped.service.provider.api.ProviderConfigurator;

import java.util.LinkedHashMap;
import java.util.Map;

// the rawdata store on the memory provider: it keeps the content for as long as its client lives
class RawdataMemoryContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "memory");
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration);
    }

    @Override
    protected boolean keepsContent() {
        return true;
    }

    @Override
    protected boolean keepsPositionsAfterClose() {
        return false;
    }
}
