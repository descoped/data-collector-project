package io.descoped.dc.server;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What the server's tests share of the text of specifications: the examples core's golden runs run, a text read into
 * its model, and the specifications of the test server's event feed.
 */
public final class SpecificationTexts {

    /**
     * The repository root: the nearest directory above the working directory that has the Maven wrapper's
     * {@code .mvn/wrapper/maven-wrapper.properties}, which only the root has.
     */
    public static final Path REPOSITORY = repository();

    /**
     * The example specifications, which core's golden runs run.
     */
    public static final Path SPECS = REPOSITORY.resolve("data-collector-core/src/test/specs");

    /**
     * The specification of the event feed of dc's tests ({@code EventFeed}), its source's URL a placeholder
     * ({@code http://0.0.0.0:PORT}) a test fills in.
     */
    public static final Path PAGE_TEST = Path.of("src/test/resources/page-test.dc");

    private SpecificationTexts() {
    }

    private static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(".mvn/wrapper/maven-wrapper.properties"))) {
                return dir;
            }
        }
        throw new IllegalStateException(".mvn/wrapper/maven-wrapper.properties not found above "
                + Path.of("").toAbsolutePath());
    }

    /**
     * A text read into its model; the test fails when the text has a diagnostic.
     *
     * @param text the text
     * @return the model
     */
    public static Specification read(String text) {
        ReadResult read = SpecificationReader.read("test.dc", text);
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    /**
     * The text of {@code WORKER-TEST}, which pages through the event feed of dc's tests ({@code /api/events},
     * {@code EventFeed}) and stores each entry and its event document.
     *
     * @param baseURL   the URL of the feed's host, {@code EventFeed.root}
     * @param pageQuery what the URL of a page adds to its query, such as {@code &stopAt=1000}
     * @param eventPath what the URL of an event document adds after its id, such as {@code ?type=event}
     * @return the text
     */
    public static String eventFeed(String baseURL, String pageQuery, String eventPath) {
        return """
                specification WORKER-TEST "feed of the mock service" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "topic"
                  source "%s" {
                    header accept = "application/xml"
                    header origin = "http://localhost"
                  }

                  feed page-loop "/api/events?position=${fromPosition}&pageSize=10%s" {
                    accept 200..299
                    start fromPosition = 1
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                      call event-doc(eventId = xpath '/entry/event-id')
                    }
                    next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }

                  get event-doc(eventId) "/api/events/${eventId}%s" {
                    store event-doc
                  }
                }
                """.formatted(baseURL, pageQuery, eventPath);
    }
}
