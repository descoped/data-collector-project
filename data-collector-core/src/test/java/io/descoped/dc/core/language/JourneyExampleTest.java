package io.descoped.dc.core.language;

import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * The example of a journey by requests in docs/language/journey.md, read from the document: it reads and checks with
 * no diagnostic, and against a job of three parts, numbered from 0, it reads exactly batches 0, 1 and 2. The example
 * said `stop when batch = parts`, which asks for one batch more than the job has (real-source test plan, E4).
 */
class JourneyExampleTest {

    static final String HEADING = "## A journey by requests";
    static final String FENCE = "```";
    static final int PARTS = 3;

    // the directory of the language's documents, docs/language of the repository: the first directory above the
    // working directory that holds it
    static Path documents() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path documents = dir.resolve("docs/language");
            if (Files.isRegularFile(documents.resolve("feature.schema.json"))) {
                return documents;
            }
        }
        throw new IllegalStateException("docs/language not found above " + Path.of("").toAbsolutePath());
    }

    // the first code block of dc after the heading of the journey by requests
    static String example() throws IOException {
        String document = Files.readString(documents().resolve("journey.md"));
        String section = document.substring(document.indexOf(HEADING));
        String block = section.substring(section.indexOf(FENCE + "dc\n") + (FENCE + "dc\n").length());
        return block.substring(0, block.indexOf(FENCE));
    }

    // a job j1 of three parts, done at its first look; each batch names itself and holds two customers
    static Answer answer(Received request) {
        String path = request.path();
        if (path.equals("/v1/extracts")) {
            return Answer.json(201, "{\"jobId\": \"j1\"}");
        }
        if (path.equals("/v1/extracts/j1")) {
            return Answer.json("{\"status\": \"done\", \"parts\": " + PARTS + "}");
        }
        String prefix = "/v1/extracts/j1/batches/";
        if (path.startsWith(prefix)) {
            int batch = Integer.parseInt(path.substring(prefix.length()));
            if (batch < PARTS) {
                return Answer.json("{\"batch\": " + batch + ", \"customers\": [{\"id\": \"c" + batch + "a\"}, {\"id\": \"c"
                        + batch + "b\"}]}");
            }
        }
        return Answer.json(404, "{\"error\": \"no such batch\"}");
    }

    @Test
    void theExampleReadsAndChecksWithoutADiagnostic() throws IOException {
        ReadResult read = SpecificationReader.read("journey.md", example(), SpecificationCheck.language());

        assertEquals(List.of(), read.diagnostics());
        SpecificationCheck check = SpecificationCheck.of(read.specification());
        assertFalse(check.hasErrors(), check.diagnostics()::toString);
        assertEquals(List.of(), check.diagnostics());
    }

    @Test
    @Timeout(60)
    void theExampleReadsExactlyTheBatchesOfTheJob() throws Exception {
        try (SpecificationCase run = SpecificationCase.open().scripted("https://api.example.com")) {
            run.source().script(JourneyExampleTest::answer);

            Ending ending = run.run(example());

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /v1/extracts?from-change=0", "GET /v1/extracts/j1",
                    "GET /v1/extracts/j1/batches/0", "GET /v1/extracts/j1/batches/1",
                    "GET /v1/extracts/j1/batches/2"), run.source().lines());
            List<String> customers = new ArrayList<>();
            for (int batch = 0; batch < PARTS; batch++) {
                customers.add("c" + batch + "a");
                customers.add("c" + batch + "b");
            }
            assertEquals(customers, run.positions("customers"));
        }
    }
}
