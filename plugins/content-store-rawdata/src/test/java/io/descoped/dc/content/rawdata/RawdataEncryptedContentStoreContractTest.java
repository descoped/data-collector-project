package io.descoped.dc.content.rawdata;

import java.util.List;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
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
        return ContentStoreProvider.open("rawdata", configuration);
    }

    @Override
    protected Map<String, String> limitsConfiguration(int maxPositionBytes, int maxPublishBytes) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put(RawdataLimits.MAX_POSITION_BYTES, String.valueOf(maxPositionBytes));
        configuration.put(RawdataLimits.MAX_PUBLISH_BYTES, String.valueOf(maxPublishBytes));
        return configuration;
    }

    @Override
    protected ContentStoreLimits defaultLimits() {
        return new ContentStoreLimits(RawdataLimits.DEFAULT.maxPositionBytes(), RawdataLimits.DEFAULT.maxPublishBytes());
    }

    // the names the rawdata client refuses
    @Override
    protected List<String> notTopics() {
        return List.of("", "bad name", "-starts-with-a-dash", "a/b", "../up", "x".repeat(101));
    }

    @Override
    protected String longestTopic() {
        return "x".repeat(100);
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
