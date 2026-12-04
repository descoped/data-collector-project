package io.descoped.dc.server;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What the server's tests share of the text of specifications: the repository's examples, a text read into its model,
 * and the specification of the test server's event feed.
 */
public final class SpecificationTexts {

    /**
     * The repository root: the nearest directory above the working directory that has {@code examples/specs}.
     */
    public static final Path REPOSITORY = repository();

    /**
     * The example specifications.
     */
    public static final Path EXAMPLES = REPOSITORY.resolve("examples").resolve("specs");

    private SpecificationTexts() {
    }

    private static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve("examples").resolve("specs"))) {
                return dir;
            }
        }
        throw new IllegalStateException("examples/specs not found above " + Path.of("").toAbsolutePath());
    }

    /**
     * Whether the tests run on the engine that runs the model ({@code -Ddc.engine=model}), for a test of a behaviour
     * in which the engines differ on purpose: it asserts each engine's own outcome.
     *
     * @return {@code true} on the engine that runs the model, {@code false} on today's engine
     */
    public static boolean onTheModelEngine() {
        return "model".equals(System.getProperty("dc.engine", "nodes"));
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
     * The text of {@code WORKER-TEST}, which pages through the test server's event feed ({@code /api/events}) and
     * stores each entry and its event document.
     *
     * @param baseURL   the test server's URL
     * @param pageQuery what the URL of a page adds to its query, such as {@code &stopAt=1000}
     * @param eventPath what the URL of an event document adds after its id, such as {@code ?type=event}
     * @return the text
     */
    public static String eventFeed(String baseURL, String pageQuery, String eventPath) {
        return """
                specification WORKER-TEST "paginate mock service" {
                  topic "topic"
                  header accept = "application/xml"
                  header origin = "http://localhost"

                  var baseURL      = "%s"
                  var nextPosition = ${contentStream.lastOrInitialPosition(1)}

                  paginate page-loop {
                    cursor fromPosition = nextPosition
                    until nextPosition is null
                    read-ahead 5
                    keep-pages
                    call page()
                  }

                  get page "${baseURL}/api/events?position=${fromPosition}&pageSize=10%s" {
                    accept 200..299
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                      call event-doc(eventId = xpath '/entry/event-id')
                    }
                    next nextPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }

                  get event-doc "${baseURL}/api/events/${eventId}%s" {
                    store event-doc
                  }
                }
                """.formatted(baseURL, pageQuery, eventPath);
    }
}
