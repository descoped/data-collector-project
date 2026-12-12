package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Uses;

import java.util.List;
import java.util.Objects;

/**
 * Prints the model of a specification ({@code io.descoped.dc.api.model}) as the text of the specification language,
 * the other direction of {@link SpecificationReader}.
 * <p>
 * It builds the syntax tree of the text, one writing for each reading of the reader, and gives it to
 * {@link SpecificationFormatter#format(SpecificationFile)}, so the text is always in the one layout of the language,
 * without comments but the notes it is given ({@link PrintNotes}) and with only the blank lines the layout puts. What the model holds that the text cannot say (a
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
 * diagnostic. A message never shows the text of a template, a call or a query, since it may hold a secret: it
 * names the field. A name or an id is shown, at most 40 characters of it.
 */
public final class SpecificationPrinter {

    private SpecificationPrinter() {
    }

    /**
     * Prints a model as the language of the built-in features ({@link BuiltIn#LANGUAGE}) reads it.
     *
     * @param specification the model
     * @return the text, or what the text cannot say
     * @throws NullPointerException if the model is {@code null}
     */
    public static PrintResult print(Specification specification) {
        return print(specification, BuiltIn.LANGUAGE);
    }

    /**
     * Prints a model as a language reads it: a name the language reads as a word where the model has a name, such as
     * the name of a query language alone in a query, is what the text cannot say. The text reads back with
     * {@link SpecificationReader#read(String, String, Language)} in the same language.
     *
     * @param specification the model
     * @param language      the language
     * @return the text, or what the text cannot say
     * @throws NullPointerException if the model or the language is {@code null}
     */
    public static PrintResult print(Specification specification, Language language) {
        return print(specification, language, PrintNotes.NONE);
    }

    /**
     * Prints a model as a language reads it, with notes as comments: each line of a note is printed as
     * <code>// line</code> on a line of its own before the statement at its place ({@link PrintNotes}). The reader
     * reads no comment, so the law holds with notes: the text reads back to the model, and
     * {@code print(m, language, PrintNotes.NONE)} is {@code print(m, language)}. A note with a line that cannot be a
     * comment ({@link PrintCodes#NOTE_LINE}), or at a place the model does not have ({@link PrintCodes#NOTE_PLACE}),
     * is a diagnostic, and there is no text.
     *
     * @param specification the model
     * @param language      the language
     * @param notes         the notes
     * @return the text, or what the text cannot say
     * @throws NullPointerException if the model, the language or the notes are {@code null}
     */
    public static PrintResult print(Specification specification, Language language, PrintNotes notes) {
        Objects.requireNonNull(specification, "specification");
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(notes, "notes");
        Printing printing = new Printing(language, notes);
        Name id = printing.name(specification.id(), null, "id", "the id of the specification");
        StringLiteral name = ValueWriter.plain(printing, specification.name(), null, "name",
                "the name of the specification");
        List<Header> headers = new HeaderWriter(printing).headers(specification);
        List<Function> functions = new FunctionWriter(printing).functions(specification);
        // the uses line last: the writers have told what the text uses
        Uses uses = printing.usesLine(specification.uses());
        io.descoped.dc.dsl.syntax.Specification tree = new io.descoped.dc.dsl.syntax.Specification(
                Printing.NO_SPAN, printing.trivia(PrintNotes.Place.specification(), false), id, name, uses, headers,
                functions, Leading.NONE);
        printing.notesPrinted();
        List<Diagnostic> diagnostics = printing.diagnostics();
        if (!diagnostics.isEmpty()) {
            return new PrintResult(null, diagnostics);
        }
        return new PrintResult(SpecificationFormatter.format(new SpecificationFile(Printing.NO_SPAN, tree,
                Leading.NONE)), List.of());
    }
}
