package io.descoped.dc.examples.embedding;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * The application collects from a scripted source: two pages, the second of them the last, into a store in memory; and
 * it tries a saved page without sending it. Its specification is tested with the test kit
 * (docs/developer/testkit.md). The application is a named module and core is one, so what it uses of core is what core exports.
 */
class CollectTest {

    static final String FIRST = """
            {"entries": [{"id": "a"}, {"id": "b"}], "next": 2}""";
    static final String LAST = """
            {"entries": [{"id": "c"}], "next": null}""";

    @Test
    void thatTheApplicationAndCoreAreNamedModules() {
        assertEquals("io.descoped.dc.examples.embedding", Collect.class.getModule().getName());
        assertEquals("io.descoped.dc.core", Worker.class.getModule().getName());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void thatItCollectsEveryEntryOfTheSource() throws InterruptedException {
        ScriptedSource source = new ScriptedSource();
        source.script(request -> switch (request.line()) {
            case "GET /events?page=1" -> Answer.json(FIRST);
            case "GET /events?page=2" -> Answer.json(LAST);
            default -> Answer.text(404, "no such page");
        });

        Collect.Collected collected;
        try (SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source)) {
            collected = Collect.collect(Collect.specification(), Collect.configuration(
                    host.mapping("https://api.example.com", ScriptedSource.NAME)));
        }

        assertEquals(WorkerStatus.COMPLETED, collected.status());
        assertEquals(List.of("a", "b", "c"), collected.positions());
        assertEquals(List.of("{\"id\":\"a\"}", "{\"id\":\"b\"}", "{\"id\":\"c\"}"), collected.entries());
        assertEquals(List.of("GET /events?page=1", "GET /events?page=2"), source.lines());
    }

    // the text of the application, tested with the kit: what it stores, and that a run interrupted at an entry of the
    // second page resumes to the same stream
    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void thatItsSpecificationResumesWhereItWasInterrupted() throws InterruptedException {
        String text = new String(Collect.resource("/events.dc"), StandardCharsets.UTF_8);
        try (SpecificationCase events = SpecificationCase.open().scripted("https://api.example.com")) {
            events.source().script(request -> Answer.json("1".equals(request.query("page")) ? FIRST : LAST));

            events.assertResumes(text, "events", "c");

            assertEquals(List.of("a", "b", "c"), events.positions("events"));
            assertEquals(List.of("1", "2"), events.pages("events"));
        }
    }

    @Test
    void thatItTriesASavedPageWithoutSendingIt() {
        Specification specification = Collect.specification();

        DryRun.Result page = Collect.tryPage(specification, Collect.resource("/page.json"));

        assertNull(page.failure());
        assertEquals("https://api.example.com/events?page=1", page.request().url());
        assertEquals(List.of("a", "b"), page.items().stream().map(DryRun.Item::position).toList());
        assertEquals("2", String.valueOf(page.next()));
    }
}
