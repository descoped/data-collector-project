package io.descoped.dc.testkit.draft;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every API document reader does, as tests: a reader's test class extends it, gives the reader, a document
 * of its format, documents it must refuse and one that names a URL to read, and passes. dc relies on it in this way:
 * <ul>
 *     <li><b>It says what it is.</b> Its name is a name, the same each time, and it knows a document of its own by the
 *     document's first bytes, and not a text of no format.</li>
 *     <li><b>The same bytes give the same outline.</b> It keeps nothing between calls: the resources and the outline
 *     of a document are equal each time they are read.</li>
 *     <li><b>It fetches nothing.</b> A document that names a URL to read (a reference, a schema, a DTD) is read
 *     without a request to it: the contract serves the URL and holds that it gets none.</li>
 *     <li><b>It refuses what is not safe or not of its format</b>, such as a DOCTYPE or an external entity, with an
 *     {@link ApiDocumentException} whose message holds no text of the document and which has no cause: the contract
 *     puts a marker in each document it must refuse and reads the message for it. A resource the document does not
 *     have is refused the same way.</li>
 *     <li><b>An outline holds names, not text.</b> Every text of an outline is a name, an enum value or a number of
 *     at most 80 characters, a path, or a sentence of the reader's own, none with a character that does not show:
 *     the records refuse anything else, and the contract reads every text of the outline again.</li>
 *     <li><b>A document is bounded.</b> {@link ApiDocument} refuses one larger than {@value ApiDocument#MOST_BYTES}
 *     bytes, so no reader is given one.</li>
 * </ul>
 */
public abstract class ApiDocumentReaderContract {

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*");
    private static final int HEAD = 4096;

    /**
     * Creates the contract's tests.
     */
    protected ApiDocumentReaderContract() {
        // the subclass gives the reader and its documents
    }

    /**
     * The reader under test, made as dc makes it.
     *
     * @return the reader
     */
    protected abstract ApiDocumentReader reader();

    /**
     * A document of the reader's format with at least one resource.
     *
     * @return the document
     */
    protected abstract ApiDocument document();

    /**
     * Documents the reader must refuse, each holding the marker: a DOCTYPE, an external entity, a document that is
     * not well-formed, one of another version.
     *
     * @param marker a text that no message of a refusal may hold
     * @return the documents
     */
    protected abstract List<byte[]> refused(String marker);

    /**
     * A document that names a URL as something to read, such as a reference to another document; the reader reads it
     * or refuses it, and never requests the URL.
     *
     * @param url the URL
     * @return the document
     */
    protected abstract byte[] referencing(String url);

    @Test
    void itHasANameAndKnowsItsOwnDocument() {
        ApiDocumentReader reader = reader();
        assertTrue(NAME.matcher(reader.name()).matches(), "the name is lower-case letters, digits and -");
        assertEquals(reader.name(), reader().name());
        assertFalse(reader.title().isBlank(), "the title");
        byte[] bytes = document().bytes();
        assertTrue(reader.reads(Arrays.copyOf(bytes, Math.min(bytes.length, HEAD))), "it recognizes its own document");
        assertFalse(reader.reads("A text of no format at all.".getBytes(StandardCharsets.UTF_8)), "a plain text");
    }

    @Test
    void theSameBytesGiveTheSameOutline() throws ApiDocumentException {
        List<String> resources = reader().resources(document());
        assertFalse(resources.isEmpty(), "the document has a resource");
        assertEquals(resources, reader().resources(document()));
        for (String resource : resources) {
            ApiOutline outline = reader().read(document(), List.of(resource));
            assertEquals(outline, reader().read(document(), List.of(resource)), resource);
            assertEquals(1, outline.resources().size(), resource);
        }
    }

    @Test
    void anOutlineHoldsNamesNotText() throws ApiDocumentException {
        // what a command lists to a terminal shows as well
        List<String> listed = new ArrayList<>();
        texts(reader().resources(document()), "resources", listed);
        assertEquals(List.of(), listed);
        for (String resource : reader().resources(document())) {
            List<String> breaks = new ArrayList<>();
            texts(reader().read(document(), List.of(resource)), "outline", breaks);
            assertEquals(List.of(), breaks, resource);
        }
    }

    @Test
    void whatItMustRefuseIsRefusedWithoutItsText() {
        String marker = "marker-" + UUID.randomUUID();
        List<byte[]> documents = refused(marker);
        assertFalse(documents.isEmpty(), "the documents to refuse");
        for (byte[] bytes : documents) {
            ApiDocument document = new ApiDocument("refused.doc", bytes, null);
            refusedWithout(marker, () -> reader().resources(document));
            refusedWithout(marker, () -> reader().read(document, List.of("/" + marker)));
        }
    }

    @Test
    void aResourceTheDocumentDoesNotHaveIsRefused() {
        String marker = "marker-" + UUID.randomUUID();
        refusedWithout("\u0000", () -> reader().read(document(), List.of("/" + marker)));
    }

    @Test
    void itFetchesNothing() {
        try (SourceHost host = SourceHost.start()) {
            ScriptedSource source = new ScriptedSource();
            host.serve(ScriptedSource.NAME, source);
            String url = host.url(ScriptedSource.NAME) + "/referenced";
            ApiDocument document = new ApiDocument("referencing.doc", referencing(url), null);
            try {
                for (String resource : reader().resources(document)) {
                    reader().read(document, List.of(resource));
                }
            } catch (ApiDocumentException e) {
                // a refusal fetches nothing either
                assertNull(e.getCause());
            }
            assertEquals(List.of(), source.lines(), "the reader requested what the document names");
        }
    }

    @Test
    void aDocumentIsBounded() {
        assertThrows(IllegalArgumentException.class,
                () -> new ApiDocument("large.doc", new byte[ApiDocument.MOST_BYTES + 1], null));
    }

    @FunctionalInterface
    private interface Reading {
        Object read() throws ApiDocumentException;
    }

    private static void refusedWithout(String marker, Reading reading) {
        try {
            reading.read();
            fail("the reader did not refuse it");
        } catch (ApiDocumentException e) {
            assertNull(e.getCause(), "a refusal has no cause");
            assertFalse(e.getMessage() == null || e.getMessage().isBlank(), "a refusal states the reason");
            assertFalse(e.getMessage().contains(marker), () -> "the refusal shows the document: " + e.getMessage());
        } catch (RuntimeException e) {
            fail("a reader refuses with ApiDocumentException, not " + e.getClass().getName());
        }
    }

    // every text of a record of the outline, and of its lists and records, shows each of its characters
    private static void texts(Object value, String at, List<String> breaks) {
        switch (value) {
            case null -> {
                // a field the outline leaves out
            }
            case String text -> {
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                            || Character.getType(c) == Character.LINE_SEPARATOR
                            || Character.getType(c) == Character.PARAGRAPH_SEPARATOR) {
                        breaks.add(at + " contains an invisible character");
                        return;
                    }
                }
                if (text.length() > 1000) {
                    breaks.add(at + " is longer than a path");
                }
            }
            case List<?> list -> {
                for (int i = 0; i < list.size(); i++) {
                    texts(list.get(i), at + "[" + i + "]", breaks);
                }
            }
            case Record parts -> {
                for (RecordComponent component : parts.getClass().getRecordComponents()) {
                    try {
                        texts(component.getAccessor().invoke(parts), at + "." + component.getName(), breaks);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            default -> {
                // a number, a boolean, an enum
            }
        }
    }
}
