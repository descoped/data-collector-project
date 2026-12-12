package io.descoped.dc.testkit.draft;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.PrintResult;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationPrinter;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.dsl.model.draft.Draft;
import io.descoped.dc.dsl.model.draft.DraftChoices;
import io.descoped.dc.dsl.model.draft.SpecificationDrafts;
import io.descoped.dc.testkit.golden.Golden;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Drafts of specifications from API documents, as dc's command {@code DraftSpecification} makes them: a reader reads
 * the outline of the resources, dc drafts the model with its comments and warnings, prints it, reads the text back
 * (the same model, no diagnostic) and checks it as the server checks a body. A test holds the text and its codes as
 * golden files ({@link #assertGolden(Drafted, Path)}).
 * <pre>{@code
 * Drafted users = Drafts.draft(reader, new ApiDocument("graph.xml", bytes, "https://graph.microsoft.com/v1.0"),
 *         List.of("/users/delta"), "GRAPH-USERS", null);
 * Drafts.assertGolden(users, Path.of("src/test/resources/golden/graph-users.dc"));
 * }</pre>
 */
public final class Drafts {

    private Drafts() {
    }

    /**
     * A draft as text, and the codes of what a person acts on: the draft's warnings ({@code draft.*}), then the
     * check's diagnostics, each an error's code with {@code (error)} after it.
     *
     * @param text  the text of the draft, with its comments
     * @param codes the codes, in order
     */
    public record Drafted(String text, List<String> codes) {

        /**
         * Creates the draft; the list is copied.
         *
         * @param text  the text
         * @param codes the codes
         */
        public Drafted {
            Objects.requireNonNull(text, "text");
            codes = List.copyOf(codes);
        }
    }

    /**
     * Drafts a specification: reads the outline, drafts and prints it, reads the text back, which must give the same
     * model and no diagnostic, and checks the model as the server checks a body.
     *
     * @param reader    the reader of the document's format
     * @param document  the document
     * @param resources the resources to draft
     * @param id        the id of the specification
     * @param topic     its topic, or {@code null} for the id in lower case
     * @return the draft
     * @throws ApiDocumentException if the reader cannot read the document or a resource
     */
    public static Drafted draft(ApiDocumentReader reader, ApiDocument document, List<String> resources, String id,
                                String topic) throws ApiDocumentException {
        ApiOutline outline = reader.read(document, resources);
        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices(id, topic));
        PrintResult printed = SpecificationPrinter.print(draft.specification(), SpecificationCheck.language(),
                draft.notes());
        if (printed.hasErrors()) {
            return fail("The draft does not print: " + lines(printed.diagnostics()));
        }
        ReadResult read = SpecificationReader.read(document.fileName(), printed.text(), SpecificationCheck.language());
        if (!read.diagnostics().isEmpty()) {
            return fail("The draft does not read back: " + lines(read.diagnostics()) + "\n" + printed.text());
        }
        assertEquals(draft.specification(), read.specification(), () -> "The draft reads back as another model:\n"
                + printed.text());
        List<String> codes = new ArrayList<>(draft.codes());
        for (Diagnostic diagnostic : SpecificationCheck.of(read.specification()).diagnostics()) {
            codes.add(diagnostic.code() + (diagnostic.isError() ? " (error)" : ""));
        }
        return new Drafted(printed.text(), codes);
    }

    /**
     * Holds a draft as golden files: its text at the path, and its codes, one a line, beside it with the extension
     * {@code .codes} in the place of {@code .dc}. Run with {@code -Dgolden.update=true} to write them anew after a
     * deliberate change, and read their difference.
     *
     * @param drafted the draft
     * @param text    the golden file of its text, {@code <name>.dc}
     */
    public static void assertGolden(Drafted drafted, Path text) {
        String name = text.getFileName().toString();
        String stem = name.endsWith(".dc") ? name.substring(0, name.length() - ".dc".length()) : name;
        Golden.assertGolden(drafted.text(), text);
        Golden.assertGolden(drafted.codes().stream().map(code -> code + "\n").collect(Collectors.joining()),
                text.resolveSibling(stem + ".codes"));
    }

    private static String lines(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::toString).collect(Collectors.joining("\n", "\n", ""));
    }
}
