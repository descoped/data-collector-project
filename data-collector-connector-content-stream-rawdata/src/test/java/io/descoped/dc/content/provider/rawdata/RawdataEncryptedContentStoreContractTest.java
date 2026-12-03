package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.test.content.ContentStoreContract;
import io.descoped.service.provider.api.ProviderConfigurator;

import java.util.LinkedHashMap;
import java.util.Map;

// the rawdata store with encryption on: the contract holds, and what it stores is longer than what it was given
class RawdataEncryptedContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("rawdata.encryption.key", "a made-up password");
        configuration.put("rawdata.encryption.salt", "a made-up salt");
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

    @Override
    protected boolean encrypts() {
        return true;
    }
}
