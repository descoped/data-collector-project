package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.SpecificationFile;

import java.util.List;
import java.util.Objects;

/**
 * Prints the model of a specification ({@code io.descoped.dc.api.model}) as the text of the specification language,
 * the other direction of {@link SpecificationReader}.
 * <p>
 * It builds the syntax tree of the text, one writing for each reading of the reader, and gives it to
 * {@link SpecificationFormatter#format(SpecificationFile)}, so the text is always in the one layout of the language,
 * without comments and with only the blank lines the layout puts. What the model holds that the text cannot say (a
 * name that is not a name of the language, a text with a line break, a duration that no unit gives exactly, a
 * model the reader would refuse; {@link PrintCodes}) is a diagnostic, and there is no text: it never gives a text
 * that reads back as another model.
 * <p>
 * <b>The law.</b> For every model {@code m} that prints, {@code SpecificationReader.read(file, print(m).text())} has
 * no diagnostic and gives a model equal to {@code m}: equal as records, and also in the order of every list and map
 * (record equality does not compare the order of a map). The one exception is the order of the functions: the text
 * starts at its first function, so the start function is printed first and the others after it in their order; a
 * model whose start function is not its first comes back with it first, which is equal as records.
 * <p>
 * It is a pure function. It takes time linear in the size of the model, and its recursion is no deeper than the
 * items and each blocks of the model nest, at most 64, the most the parser reads: a model nested deeper is a
 * diagnostic. A message never shows the text of a template, an expression or a query, since it may hold a secret: it
 * names the field. A name or an id is shown, at most 40 characters of it.
 */
public final class SpecificationPrinter {

    private SpecificationPrinter() {
    }

    /**
     * Prints a model.
     *
     * @param specification the model
     * @return the text, or what the text cannot say
     * @throws NullPointerException if the model is {@code null}
     */
    public static PrintResult print(Specification specification) {
        Objects.requireNonNull(specification, "specification");
        Printing printing = new Printing();
        io.descoped.dc.dsl.syntax.Specification tree = new io.descoped.dc.dsl.syntax.Specification(
                Printing.NO_SPAN, Printing.NO_TRIVIA,
                printing.name(specification.id(), null, "id", "the id of the specification"),
                ValueWriter.plain(printing, specification.name(), null, "name", "the name of the specification"),
                new HeaderWriter(printing).headers(specification),
                new FunctionWriter(printing).functions(specification), Leading.NONE);
        List<Diagnostic> diagnostics = printing.diagnostics();
        if (!diagnostics.isEmpty()) {
            return new PrintResult(null, diagnostics);
        }
        return new PrintResult(SpecificationFormatter.format(new SpecificationFile(Printing.NO_SPAN, tree,
                Leading.NONE)), List.of());
    }
}
