package io.descoped.dc.samples.moveit.test;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * This test cases demonstrates a generic way to collect files from MoveIt Automation Server, with
 * {@code examples/specs/moveit-test-spec.dc}, the text core's golden run (MoveItGoldenRunTest) replays.
 * <p>
 * The MoveIt REST API resources is a handle oriented API. There are some limitations to be aware of:
 * <p>
 * - A Folder is identified by a reference-id and the API doesn't provide any specific method that refers to a folder.
 * Henceforth, you need to list all folders from root and filter for folder-name to obtain the reference-id (function: find-root-folder)
 * <p>
 * - A Folder contains Files that must be sorted ascending and by updateTime in order to have a predictable forward cursor
 * <p>
 * - There is no API that allows pagination from a specific file, thus we have to maintain a page-position.
 * This may cause re-fetching of already downloaded files when the collection resumes. (function: loop and page)
 * The preferred (unsupported) strategy would be to specify a file as a starting point and let pagination continue from a given position.
 * <p>
 * MoveIt REST API: https://docs.ipswitch.com/MOVEit/Transfer2018/API/rest/
 * <p>
 * Pre-requisite:
 * <p>
 * Copy 'src/test/resources/application-sample.properties' to 'src/test/resources/application-ignore.properties' and
 * configure your username and password.
 */
class MoveItDownloadTest {

    static final DynamicConfiguration configuration = DynamicConfiguration.builder()
            .classpath("application-ignore.properties")
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "memory")
            .value("data.collector.worker.threads", "20")
            .value("data.collector.http.version", Client.Version.HTTP_1_1.name())
            .value("data.collector.http.followRedirects", Client.Redirect.ALWAYS.name())
            .build();

    @Disabled("Needs a MoveIt account (moveIt.server.url, username and password in application-override.properties)")
    @Test
    void consumeMoveItFiles() {
        Map<String, String> settings = new LinkedHashMap<>(configuration.asMap());
        // the server of the configuration, in place of the example's source
        settings.put("data.collector.http.hostMapping", "https://moveitapitest.ssb.no="
                + configuration.find("spec.moveIt.server.url").orElseThrow());
        Worker.newBuilder()
                .configuration(settings)
                .specification(ExampleSpecifications.load("moveit-test"))
                .build()
                .run();
    }
}
