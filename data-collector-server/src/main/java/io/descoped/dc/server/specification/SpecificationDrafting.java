package io.descoped.dc.server.specification;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.PrintResult;
import io.descoped.dc.dsl.model.SpecificationPrinter;
import io.descoped.dc.dsl.model.draft.Draft;
import io.descoped.dc.dsl.model.draft.DraftChoices;
import io.descoped.dc.dsl.model.draft.SpecificationDrafts;

import java.util.Arrays;
import java.util.List;
import java.util.ServiceLoader;
import java.util.regex.Pattern;

/**
 * Drafting a specification from an API document, which the image's draft command and
 * {@code POST /specifications/draft} share: the reader of the document is the one named, or the one that knows it by
 * its first bytes; its outline of the chosen resources is drafted, printed with the notes of the draft, read back and
 * checked. Nothing a document names is fetched.
 */
public final class SpecificationDrafting {

    /** The id of a draft when the person gives none. */
    public static final String DEFAULT_ID = "DRAFT";

    private static final Pattern ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    // the first bytes a reader knows its format by
    private static final int HEAD = 4096;

    private SpecificationDrafting() {
    }

    /**
     * A drafted specification: its text, or what the text cannot say.
     *
     * @param text        the text, or {@code null} when the draft cannot be printed
     * @param unprintable what the text cannot say, empty when there is a text
     * @param warnings    what a person must act on before it runs
     * @param diagnostics the check's diagnostics of the text
     */
    public record Drafted(String text, List<Diagnostic> unprintable, List<Diagnostic> warnings,
                          List<Diagnostic> diagnostics) {

        /**
         * Creates it; the lists are copied.
         *
         * @param text        the text
         * @param unprintable what the text cannot say
         * @param warnings    the warnings
         * @param diagnostics the diagnostics
         */
        public Drafted {
            unprintable = List.copyOf(unprintable);
            warnings = List.copyOf(warnings);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    /**
     * The readers dc has, which its plug-ins give.
     *
     * @return the readers
     * @throws java.util.ServiceConfigurationError if a reader cannot be loaded
     */
    public static List<ApiDocumentReader> readers() {
        return Providers.of(ApiDocumentReader.class).stream().map(ServiceLoader.Provider::get).toList();
    }

    /**
     * Whether a text is an id of a specification, as a draft takes it.
     *
     * @param id the id
     * @return {@code true} for an ASCII letter or {@code _}, then letters, digits, {@code _} and {@code -}
     */
    public static boolean isId(String id) {
        return ID.matcher(id).matches();
    }

    /**
     * The readers that know a document by its first bytes: one, when the document has a reader to draft it with.
     *
     * @param readers the readers to choose from
     * @param bytes   the bytes of the document
     * @return those that read it
     */
    public static List<ApiDocumentReader> reading(List<ApiDocumentReader> readers, byte[] bytes) {
        byte[] head = Arrays.copyOf(bytes, Math.min(bytes.length, HEAD));
        return readers.stream().filter(reader -> reader.reads(head)).toList();
    }

    /**
     * Drafts the chosen resources of a document, prints the draft and checks the text.
     *
     * @param reader    the document's reader
     * @param document  the document
     * @param resources the resources, at least one
     * @param id        the id of the specification ({@link #isId})
     * @param topic     the topic, or {@code null} for the id in lower case
     * @return the draft
     * @throws ApiDocumentException if the reader refuses the document or a resource
     */
    public static Drafted draft(ApiDocumentReader reader, ApiDocument document, List<String> resources,
                                String id, String topic) throws ApiDocumentException {
        Draft draft = SpecificationDrafts.draft(reader.read(document, resources), new DraftChoices(id, topic));
        PrintResult printed = SpecificationPrinter.print(draft.specification(), SpecificationCheck.language(),
                draft.notes());
        if (printed.hasErrors()) {
            return new Drafted(null, printed.diagnostics(), draft.warnings(), List.of());
        }
        return new Drafted(printed.text(), List.of(), draft.warnings(),
                SpecificationBody.check(document.fileName(), printed.text()).diagnostics());
    }
}
