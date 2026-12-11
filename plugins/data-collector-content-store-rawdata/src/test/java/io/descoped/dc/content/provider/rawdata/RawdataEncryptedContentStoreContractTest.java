package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.testkit.contract.ContentStoreContract;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

// the rawdata store with encryption on, its key read from a directory of secret files: the contract holds,
// and what it stores is longer than what it was given
class RawdataEncryptedContentStoreContractTest extends ContentStoreContract {

    @TempDir
    static Path secrets;

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "memory");
        configuration.putAll(EncryptionFailsClosedTest.mounted(secrets, EncryptionFailsClosedTest.KEY));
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

    @Override
    protected boolean encrypts() {
        return true;
    }
}
