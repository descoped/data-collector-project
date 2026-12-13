package io.descoped.dc.content.discarding.tests;

import java.util.List;
import java.util.LinkedHashMap;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.dc.api.content.ContentStoreLimits;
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
