package io.descoped.dc.server;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.api.internal.Providers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The image's command that drafts a specification from an API document: what it prints on each stream, and its exit
 * status, with a reader of the test's own, which knows a document by its first word, and with the readers dc has,
 * the plug-ins the image ships.
 */
class DraftSpecificationTest {

    @TempDir
    Path dir;

    // what a draft printed on each stream, and its status
    record Run(int status, String out, String err) {
    }

    static Run draftWith(Supplier<List<ApiDocumentReader>> readers, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status;
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
             PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            status = readers == null ? DraftSpecification.draft(List.of(args), outStream, errStream)
                    : DraftSpecification.draft(List.of(args), outStream, errStream, readers);
        }
        return new Run(status, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    static Run draft(String... args) {
        return draftWith(() -> List.of(new Things()), args);
    }

    String document(String content) throws IOException {
        return Files.writeString(dir.resolve("things.api"), content).toString();
    }

    @Test
    void theTextAloneGoesToStandardOutputAndTheWarningsToStandardError() throws IOException {
        String document = document("things-api 1");
        Run run = draft(document, "--service", "https://things.example.test/api", "--resource", "/things",
                "--id", "THINGS");

        assertEquals(CheckSpecifications.VALID, run.status(), run::toString);
        assertTrue(run.out().startsWith("// A draft by dc from Things 1 document (example.things), for /things."),
                run::out);
        assertTrue(run.out().contains("specification THINGS \"Draft: things of example.things\" {"), run::out);
        assertTrue(run.out().contains("  source \"https://things.example.test\"\n"), run::out);
        assertTrue(run.out().contains("    start link = \"/api/things\"\n"), run::out);
        assertEquals(List.of(document + ": WARNING draft.no-login (specification) (logins): the document declares"
                + " no login", document + ": WARNING draft.no-version things#0 (key): thing has no version"),
                run.err().lines().toList());
    }

    @Test
    void withoutAResourceItListsTheDocumentsResources() throws IOException {
        Run run = draft(document("things-api 1"));

        assertEquals(CheckSpecifications.VALID, run.status(), run::toString);
        assertEquals("/things\n/others\n", run.out());
        assertEquals("", run.err());
    }

    @Test
    void aResourceTheDocumentDoesNotHaveIsAnError() throws IOException {
        Run run = draft(document("things-api 1"), "--resource", "/nothing");

        assertEquals(CheckSpecifications.INVALID, run.status(), run::toString);
        assertEquals("", run.out());
        assertTrue(run.err().contains("the document has no resource /nothing"), run::err);
    }

    @Test
    void aWrongCallSaysWhyAndPrintsNothing() throws IOException {
        String document = document("things-api 1");
        for (String[] call : List.of(new String[]{}, new String[]{"--resource", "/things"},
                new String[]{dir.resolve("none.api").toString()}, new String[]{dir.toString()},
                new String[]{document, "--unknown", "x"}, new String[]{document, "--id"},
                new String[]{document, "--id", "not an id"}, new String[]{document, "--reader", "other"},
                new String[]{document, document})) {
            Run run = draft(call);
            assertEquals(CheckSpecifications.WRONG_CALL, run.status(), () -> List.of(call) + ": " + run);
            assertEquals("", run.out(), () -> List.of(call).toString());
            assertFalse(run.err().isBlank(), () -> List.of(call).toString());
        }
    }

    @Test
    void aWrongCallPrintsNoCharacterThatDoesNotShow() throws IOException {
        String document = document("things-api 1");
        for (String[] call : List.of(new String[]{document, "--reader", "other\u001b[2J"},
                new String[]{document, "--unknown\u001b[2J", "x"}, new String[]{document, "--\u001b[2J"})) {
            Run run = draft(call);
            assertEquals(CheckSpecifications.WRONG_CALL, run.status(), () -> List.of(call) + ": " + run);
            assertFalse(run.err().contains("\u001b"), run::err);
            assertTrue(run.err().contains("?[2J"), run::err);
        }
    }

    @Test
    void aDocumentNoReaderKnowsIsAWrongCall() throws IOException {
        Run run = draft(document("something else"), "--resource", "/things");

        assertEquals(CheckSpecifications.WRONG_CALL, run.status(), run::toString);
        assertTrue(run.err().contains("no API document reader recognizes the document"), run::err);
    }

    // the readers dc has are the plug-ins the image ships, which are runtime dependencies of this module
    @Test
    void theReadersDcHasAreOdataAndOpenapi() {
        assertEquals(List.of("odata", "openapi"), Providers.of(ApiDocumentReader.class).stream()
                .map(provider -> provider.get().name()).sorted().toList());
    }

    @Test
    void anODataDocumentIsReadByTheReaderTheImageShips() throws IOException {
        Run run = draftWith(null, document("""
                <?xml version="1.0" encoding="utf-8"?>
                <edmx:Edmx Version="4.0" xmlns:edmx="http://docs.oasis-open.org/odata/ns/edmx">
                  <edmx:DataServices>
                    <Schema Namespace="Shop" xmlns="http://docs.oasis-open.org/odata/ns/edm">
                      <EntityType Name="Item">
                        <Key><PropertyRef Name="id"/></Key>
                        <Property Name="id" Type="Edm.String" Nullable="false"/>
                      </EntityType>
                      <EntityContainer Name="Container">
                        <EntitySet Name="Items" EntityType="Shop.Item"/>
                      </EntityContainer>
                    </Schema>
                  </edmx:DataServices>
                </edmx:Edmx>
                """));

        assertEquals(CheckSpecifications.VALID, run.status(), run::toString);
        assertEquals("/Items\n", run.out());
    }

    @Test
    void anOpenApiDocumentOfJsonOrYamlIsReadByTheReaderTheImageShips() throws IOException {
        Run json = draftWith(null, document("""
                {"openapi": "3.0.3", "info": {"title": "Things", "version": "1"},
                 "servers": [{"url": "https://things.example.test/api"}],
                 "paths": {"/things": {"get": {"responses": {"200": {"description": "Things",
                   "content": {"application/json": {"schema": {"type": "array",
                     "items": {"type": "object", "properties": {"id": {"type": "string"}}}}}}}}}}}}
                """));
        Run yaml = draftWith(null, document("""
                openapi: 3.0.3
                info:
                  title: Things
                  version: "1"
                servers:
                  - url: https://things.example.test/api
                paths:
                  /things:
                    get:
                      responses:
                        "200":
                          description: Things
                          content:
                            application/json:
                              schema:
                                type: array
                                items:
                                  type: object
                                  properties:
                                    id:
                                      type: string
                """));

        assertEquals(CheckSpecifications.VALID, json.status(), json::toString);
        assertEquals("/things\n", json.out());
        assertEquals(CheckSpecifications.VALID, yaml.status(), yaml::toString);
        assertEquals("/things\n", yaml.out());
    }

    @Test
    void aFailureOfTheDraftIsItsKindAlone() throws IOException {
        ApiDocumentReader failing = new Things() {
            @Override
            public ApiOutline read(ApiDocument document, List<String> resources) {
                throw new IllegalStateException("text of the document");
            }
        };
        Run run = draftWith(() -> List.of(failing), document("things-api 1"), "--resource", "/things");

        assertEquals(CheckSpecifications.FAILED, run.status(), run::toString);
        assertTrue(run.err().endsWith("the draft failed: java.lang.IllegalStateException\n"), run::err);
        assertFalse(run.err().contains("text of the document"), run::err);
    }

    // a reader of the test's own: a document that starts with things-api, of the resources /things and /others
    static class Things implements ApiDocumentReader {

        @Override
        public String name() {
            return "things";
        }

        @Override
        public String title() {
            return "Things, a format of the test";
        }

        @Override
        public boolean reads(byte[] head) {
            return new String(head, StandardCharsets.UTF_8).startsWith("things-api");
        }

        @Override
        public List<String> resources(ApiDocument document) {
            return List.of("/things", "/others");
        }

        @Override
        public ApiOutline read(ApiDocument document, List<String> resources) throws ApiDocumentException {
            for (String resource : resources) {
                if (!resources(document).contains(resource)) {
                    throw new ApiDocumentException("the document has no resource " + resource);
                }
            }
            List<Resource> read = resources.stream().map(path -> new Resource(path.substring(1), path, List.of(),
                    new ItemShape("thing", List.of("items"), List.of(List.of("id")), Found.DECLARED, null, null,
                            null), new Paging.NextLink(List.of("next"), Found.DECLARED), null,
                    new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of())).toList();
            return new ApiOutline("example.things", "Things 1", document.serviceRoot(), List.of(), read, List.of(),
                    List.of());
        }
    }
}
