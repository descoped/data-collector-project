package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.SpecificationDump;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.FormatResult;
import io.descoped.dc.dsl.SpecificationFormatter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What the tests of the printer share: a model printed, which must give a text that is a fixed point of the
 * formatter, and the law, that the text reads back as the model.
 */
final class Printed {

    static final String FILE = "printed.dc";

    private Printed() {
    }

    /**
     * The text of a model that must print; the text is a fixed point of the formatter.
     *
     * @param context what to say when it fails, such as the seed of a random model
     */
    static String text(Specification model, String context) {
        PrintResult result = SpecificationPrinter.print(model);
        if (result.hasErrors()) {
            fail(context + ": the model does not print:\n" + diagnostics(result.diagnostics()));
        }
        String text = result.text();
        FormatResult formatted = SpecificationFormatter.format(FILE, text);
        assertEquals(List.of(), formatted.diagnostics(), () -> context + ": the text has mistakes:\n" + text);
        assertEquals(text, formatted.text(), () -> context + ": the text is not a fixed point of the formatter");
        return text;
    }

    /**
     * The law: the text reads with no diagnostic as a model equal to the model printed, as records and in the order
     * of every list and map, but for the start function, which comes first.
     */
    static void assertReadsBack(Specification model, String text, String context) {
        ReadResult read = SpecificationReader.read(FILE, text);
        if (read.hasErrors()) {
            fail(context + ": the printed text has diagnostics:\n" + Texts.diagnostics(read.diagnostics()) + "\n"
                    + text);
        }
        assertEquals(model, read.specification(), () -> context + ": the model read back is another one:\n" + text);
        assertEquals(SpecificationDump.dump(startFirst(model)), SpecificationDump.dump(read.specification()),
                () -> context + ": the model read back has another order:\n" + text);
    }

    /** The model with its start function first, the others after it in their order. */
    static Specification startFirst(Specification model) {
        Map<String, Function> functions = new LinkedHashMap<>();
        functions.put(model.start(), model.functions().get(model.start()));
        functions.putAll(model.functions());
        return new Specification(model.id(), model.name(), model.topic(), model.entryLimit(), model.headers(),
                model.variables(), model.certificate(), model.identities(), model.logins(), functions, model.start());
    }

    /** The diagnostics of a printing, one per line: code address (field): message. */
    static String diagnostics(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Printed::line).collect(Collectors.joining("\n"));
    }

    static String line(Diagnostic diagnostic) {
        assertNull(diagnostic.origin(), "a diagnostic of the printer has no origin");
        assertNull(diagnostic.range(), "a diagnostic of the printer has no range");
        return diagnostic.code() + " " + (diagnostic.address() == null ? "-" : diagnostic.address()) + " ("
                + diagnostic.field() + "): " + diagnostic.message();
    }
}
