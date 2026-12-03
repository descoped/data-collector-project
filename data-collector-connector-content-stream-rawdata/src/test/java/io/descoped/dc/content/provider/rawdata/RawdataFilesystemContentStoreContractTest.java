package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.test.content.ContentStoreContract;
import io.descoped.service.provider.api.ProviderConfigurator;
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
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration);
    }

    private String directory(String name) {
        try {
            return Files.createDirectories(folder.resolve(name)).toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
