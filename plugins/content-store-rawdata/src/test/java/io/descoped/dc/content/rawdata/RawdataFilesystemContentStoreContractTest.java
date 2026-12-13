package io.descoped.dc.content.rawdata;

import java.util.List;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.testkit.contract.ContentStoreContract;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

// the rawdata store on the filesystem provider: every store of one test is on the same folders, so a second store
// sees what the first one wrote
class RawdataFilesystemContentStoreContractTest extends ContentStoreContract {

    @TempDir
    Path folder;

    @Override
    protected ContentStore store(Map<String, String> limits) {
        Map<String, String> configuration = new LinkedHashMap<>(limits);
        configuration.put("rawdata.client.provider", "filesystem");
        configuration.put("filesystem.storage-folder", directory("store"));
        configuration.put("local-temp-folder", directory("temp"));
        configuration.put("avro-file.max.seconds", "3600");
        configuration.put("avro-file.max.bytes", "67108864");
        configuration.put("avro-file.sync.interval", "200");
        configuration.put("listing.min-interval-seconds", "0");
        return ContentStoreProvider.open("rawdata", configuration);
    }

    private String directory(String name) {
        try {
            return Files.createDirectories(folder.resolve(name)).toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        return true;
    }
}
