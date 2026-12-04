package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Cursor;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.IsTrue;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.Diagnostic;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A message never shows the text of a template, an expression or a query: a model can hold a secret in one, and
 * diagnostics are sent back to callers and may be logged. Every text of the model below holds the marker and cannot
 * be written, a line break or an expression that does not close; each gives a diagnostic, and no message and no
 * diagnostic's text holds any part of the marker.
 */
class PrintSecretsTest {

    private static final String SECRET = "s3cr3t";
    private static final String F = "f";
    private static final String BROKEN = SECRET + "\nline";
    private static final String UNCLOSED = SECRET + " ${a";
    private static final String UNBALANCED = SECRET + "}";
    // the texts of the model below with the marker in them
    private static final int SECRETS = 30;

    @Test
    void noMessageShowsTheTextOfATemplateAnExpressionOrAQuery() {
        List<Diagnostic> diagnostics = SpecificationPrinter.print(model()).diagnostics();
        Set<String> codes = new TreeSet<>();
        for (Diagnostic diagnostic : diagnostics) {
            codes.add(diagnostic.code());
            assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
            assertFalse(diagnostic.toString().contains(SECRET), diagnostic.toString());
        }
        assertEquals(Set.of(PrintCodes.LINE_BREAK, PrintCodes.UNBALANCED_EXPRESSION), codes);
        assertEquals(SECRETS, diagnostics.size(), () -> Printed.diagnostics(diagnostics));
    }

    private static Specification model() {
        Map<String, Function> functions = new LinkedHashMap<>();
        functions.put(F, request());
        functions.put("loop", new Paginate("loop", new Cursor("c", "v"), new IsTrue(new Expression(BROKEN)), 0, false,
                new Call(F, Map.of("a", jq(BROKEN)), List.of())));
        functions.put("upload", new Request("upload", Method.POST, new Template(UNCLOSED), Map.of(),
                new Multipart(List.of(new Part("p", new Template(BROKEN), new Expression(UNBALANCED), BROKEN))),
                null, List.of(new Accept(List.of(new StatusRange(200, 200)), new AcceptWhen(jq(BROKEN),
                List.of(BROKEN)))), List.of()));
        return new Specification("S", BROKEN, BROKEN, null, Map.of("h", List.of(new Template(UNCLOSED),
                new Expression(UNBALANCED))), Map.of("v", new Template(BROKEN)), BROKEN,
                List.of(new JwtIdentity("grant", BROKEN, new Expression(UNBALANCED), new Template(UNCLOSED),
                        new Template(BROKEN), new Expression(BROKEN), Map.<String, Value>of("c",
                        new Template(UNCLOSED)))), functions, F);
    }

    private static Request request() {
        Items items = new Items(jq(BROKEN), new Eval(null, null, new Expression(UNBALANCED)),
                Map.of("x", jq(BROKEN)), List.of(
                new Store(new Template(UNCLOSED), Map.of("e", new Template(BROKEN))),
                new Call("g", Map.of("a", new Eval(jq(BROKEN), "b", new Expression(BROKEN))), List.of()),
                new ProcessStep(BROKEN, List.of())));
        return new Request(F, Method.POST, new Template(BROKEN), Map.of(),
                new Form(new Expression(UNBALANCED), null), null, List.of(), List.of(items));
    }

    private static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }
}
