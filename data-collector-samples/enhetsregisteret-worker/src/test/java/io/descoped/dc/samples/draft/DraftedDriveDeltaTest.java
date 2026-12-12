package io.descoped.dc.samples.draft;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.draft.Drafts;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A draft against what dc already knows: the draft of a drive's delta from Microsoft Graph's metadata
 * ({@code graph-v1.0-cut.xml} of the reader {@code odata}) and the example {@code drive-delta-spec.dc}, which a person
 * wrote, run against one simulated tenant ({@link GraphTenant}, the SharePoint plug-in's simulator of Graph from
 * Microsoft's public documentation), give the same positions in the same order: on the first pass, on a pass after
 * changes, and after the tenant forgets its delta links, which it answers 410, and the feed lists the drive again.
 */
class DraftedDriveDeltaTest {

    private static final String GRAPH = "https://graph.microsoft.com";
    private static final String TOPIC = "drive-changes";

    @Test
    void theDraftAndTheExampleGiveTheSamePositions() throws ApiDocumentException, IOException,
            InterruptedException {
        String draft = Drafts.draft(odata(), new ApiDocument("graph-v1.0-cut.xml", Files.readAllBytes(cut()),
                GRAPH + "/v1.0"), List.of("/drives/{drive}/root/delta"), "DRIVE-DELTA", TOPIC).text();
        String example = ExampleSpecifications.text("drive-delta");
        GraphTenant tenant = new GraphTenant(GRAPH + "/v1.0", "https://contoso.sharepoint.com").pageSize(2);
        tenant.site("hr", "/sites/hr").drive("hr", "docs", "Documents");
        tenant.file("docs", "handbook.txt", "The handbook").folder("docs", "forms").file("docs", "leave.txt",
                "Leave").file("docs", "travel.txt", "Travel");
        String drive = tenant.driveId("docs");
        try (SpecificationCase drafted = tenantCase(tenant, drive); SpecificationCase written = tenantCase(tenant,
                drive)) {
            drafted.run(draft).assertCompleted();
            written.run(example).assertCompleted();
            assertFalse(written.positions(TOPIC).isEmpty(), "the example lists the drive");
            assertEquals(written.positions(TOPIC), drafted.positions(TOPIC), "the first pass");
            int first = drafted.positions(TOPIC).size();

            tenant.file("docs", "new.txt", "New").file("docs", "handbook.txt", "The handbook, again")
                    .delete("docs", "travel.txt");
            drafted.run(draft).assertCompleted();
            written.run(example).assertCompleted();
            assertEquals(written.positions(TOPIC), drafted.positions(TOPIC), "a pass after changes");
            int second = drafted.positions(TOPIC).size();
            assertTrue(second > first, "the pass after changes writes them");
            assertTrue(drafted.source().lines().stream().anyMatch(line -> line.contains("/root/delta?token=")),
                    "the pass after changes asks the carried delta link");

            tenant.forgetDeltaLinks().file("docs", "later.txt", "Later");
            drafted.run(draft).assertCompleted();
            written.run(example).assertCompleted();
            assertEquals(written.positions(TOPIC), drafted.positions(TOPIC), "a pass after a 410");
            assertTrue(drafted.positions(TOPIC).size() > second + 1, "the drive is listed again after the 410");
        }
    }

    private static SpecificationCase tenantCase(GraphTenant tenant, String drive) {
        SpecificationCase tenantCase = SpecificationCase.open().scripted(GRAPH).parameter("drive", drive);
        tenantCase.source().script(tenant::answer);
        tenantCase.source().answerHeaders(_ -> tenant.headers());
        return tenantCase;
    }

    // the reader odata, as dc finds it among the providers
    private static ApiDocumentReader odata() {
        return Providers.own(ApiDocumentReader.class).stream().map(ServiceLoader.Provider::get)
                .filter(reader -> reader.name().equals("odata")).findFirst().orElseThrow();
    }

    // the cut of Graph's metadata the reader's tests keep, with its notice beside it
    private static Path cut() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("plugins/data-collector-draft-odata/src/test/resources/documents")
                    .resolve("graph-v1.0-cut.xml");
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        throw new IllegalStateException("the cut of Graph's metadata is not found above "
                + Path.of("").toAbsolutePath());
    }
}
