package io.descoped.dc.content.rawdata;

import java.util.List;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.testkit.contract.ContentStoreContract;

import java.util.LinkedHashMap;
import java.util.Map;

// the rawdata store on the client's provider that keeps nothing: it checks what every store checks, and drops the content
class RawdataDiscardContentStoreContractTest extends ContentStoreContract {

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "discard");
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
        return false;
    }

    @Override
    protected boolean keepsPositionsAfterClose() {
        return false;
    }
}
