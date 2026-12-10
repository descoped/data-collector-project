package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.testkit.contract.ContentStoreContract;

import java.util.LinkedHashMap;
import java.util.Map;

// the rawdata store on the memory provider: it keeps the content for as long as its client lives
class RawdataMemoryContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "memory");
        return ContentStoreInitializer.open("rawdata", configuration);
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
