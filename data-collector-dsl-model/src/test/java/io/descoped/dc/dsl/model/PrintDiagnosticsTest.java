package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.Tokens;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the text cannot say, one golden pair for each code of {@link PrintCodes}: a small model built here, and its
 * diagnostics, each with the exact code, the address of the model's record, the field and the message, as
 * {@code code address (field): message}, {@code -} for no address. Such a model gives no text. The one code that no
 * model reaches today, {@code print.not-writable}, is tested at its seam in the writers.
 */
class PrintDiagnosticsTest {

    private static final String NAME_RULE = " is not a name of the language: a name is an ASCII letter or '_', then"
            + " ASCII letters, digits, '_' and '-'";
    private static final String UNBALANCED = ": its braces do not balance, or a quote in it is not closed";
    private static final String STRING_NAME_RULE = " cannot be written: a name written as a string cannot be empty or"
            + " hold a control character";
    private static final String WHICH_NO_TOKEN = ", which no raw literal or expression of the language can hold";
    private static final String LINE_BREAK = " holds a line break" + WHICH_NO_TOKEN;
    private static final Template VALUE = new Template("v");
    private static final String F = "f";
    private static final String TOPIC = "topic";
    private static final String THE_TOPIC = "the topic";
    private static final String NEXT = "n";
    private static final String FIRST = "first";
    private static final String SECOND = "second";
    private static final LanguageQuery DOT = Models.jq(".");

    /** A model and the diagnostics it gives, one per line. */
    private record Case(String code, Specification model, String expected) {
    }

    private static List<Case> cases() {
        return List.of(
                new Case(PrintCodes.NOT_A_NAME, notNames(), """
                        print.not-a-name a b (id): the function 'a b'%1$s
                        print.not-a-name a b (headers): the header 'ContentU+0009Type'%2$s
                        print.not-a-name a b:body:parts[0] (name): the part 'U+0000'%2$s
                        print.not-a-name a b#0 (state): the state entry 'eU+000A'%2$s
                        print.not-a-name a b#1:query (language): the query language 'body' is a term of a query in \
                        the text, never the name of a language
                        print.not-a-name a b#2 (target): the function called 'fU+000Ag'%1$s""".formatted(NAME_RULE,
                        STRING_NAME_RULE)),
                new Case(PrintCodes.LINE_BREAK, lineBreaks(), """
                        print.line-break f (url): the URL of the function 'f'%1$s
                        print.line-break f (headers): the header 'h' has a value that holds a line break in an \
                        expression%2$s
                        print.line-break f#0:query (text): the text of the query%1$s""".formatted(LINE_BREAK,
                        WHICH_NO_TOKEN)),
                new Case(PrintCodes.UNBALANCED_EXPRESSION, unbalanced(), """
                        print.unbalanced-expression f (url): the URL of the function 'f' cannot be written as \
                        ${...}%1$s
                        print.unbalanced-expression f (headers): the header 'h' has a value that holds a '${' whose \
                        expression does not close%1$s""".formatted(UNBALANCED)),
                new Case(PrintCodes.INEXACT_DURATION, Models.specification(retry(Duration.ofNanos(1_500_000))),
                        "print.inexact-duration f:retry (every): the wait of the retry of the function 'f' is"
                                + " PT0.0015S, which no unit of the language (ms, s, m, h) gives in a whole number"),
                new Case(PrintCodes.OUT_OF_RANGE, Models.specification(retry(Duration.ofSeconds(Long.MAX_VALUE,
                        1_000_000))), "print.out-of-range f:retry (every): the wait of the retry of the function 'f'"
                        + " is PT2562047788015215H30M7.001S, more milliseconds, its only exact unit, than the language"
                        + " writes"),
                new Case(PrintCodes.EMPTY_MULTIPART, Models.specification(body(new Multipart(List.of()))),
                        "print.empty-multipart f (body): the multipart body of the function 'f' has no part; the text"
                                + " writes a multipart body as its part lines"),
                new Case(PrintCodes.NO_FUNCTION, new Specification("S", "s", "t", null, Map.of(), Map.of(), null,
                        List.of(), List.of(), Map.of(), F), "print.no-function - (functions): the specification has no"
                        + " function; the text has at least one"),
                new Case(PrintCodes.UNKNOWN_START, withStart(Models.specification(Models.get(F)), "g"),
                        "print.unknown-start - (start): the start 'g' is not a function of the specification; the"
                                + " text starts at its first function"),
                new Case(PrintCodes.DUPLICATE_IDENTITY, Models.specification(List.of(identity(), identity()),
                        Models.get(F)), "print.duplicate-identity - (identities): the identity 'grant' is there"
                        + " twice; the text names each identity once, by its id"),
                new Case(PrintCodes.DUPLICATE_NEXT, duplicateNext(), "print.duplicate-next f#1.0 (name): the next"
                        + " value 'n' is given twice in the function 'f'; the text reads the next values of a function"
                        + " by name"),
                new Case(PrintCodes.DUPLICATE_AUTH, withLogins(List.of(login(NEXT), login("m"))),
                        "print.duplicate-auth - (logins): the login 'api' is there twice; the text names each login"
                        + " once, by its id"),
                new Case(PrintCodes.TOO_DEEP, Models.specification(Models.get(F, nested(65))), "print.too-deep f#0"
                        + ".0".repeat(64) + " (null): items and each blocks nest deeper than 64 here; the text holds"
                        + " at most 64 in one another"));
    }

    @TestFactory
    Stream<DynamicTest> everyCaseGivesItsDiagnosticsAndNoText() {
        return cases().stream().map(test -> DynamicTest.dynamicTest(test.code(), () -> {
            PrintResult result = SpecificationPrinter.print(test.model());
            assertNull(result.text());
            assertTrue(result.hasErrors());
            assertEquals(test.expected(), Printed.diagnostics(result.diagnostics()));
            for (Diagnostic diagnostic : result.diagnostics()) {
                assertEquals(test.code(), diagnostic.code());
                assertTrue(diagnostic.isError());
            }
        }));
    }

    @Test
    void theCasesAndTheSeamCoverEveryCode() {
        Set<String> codes = new TreeSet<>();
        cases().forEach(test -> codes.add(test.code()));
        codes.add(PrintCodes.NOT_WRITABLE);
        assertEquals(new TreeSet<>(PrintCodes.ALL), codes);
        assertEquals(PrintCodes.ALL.size(), Set.copyOf(PrintCodes.ALL).size());
    }

    // No model reaches print.not-writable today: Tokens.string gives a string for every text, and Tokens.raw gives
    // nothing only for a text with a line break. The fallback is tested at its seam, the methods that take what Tokens
    // gave, with the empty result a later lexer could give: it is a diagnostic, never the stand-in printed silently.
    @Test
    void aTextThatTokensCannotWriteForAnotherReasonIsNotWritable() {
        Printing printing = new Printing();
        StepAddress query = StepAddress.of(F).step("steps", 0).part("query");
        assertEquals(Printing.STAND_IN_STRING, ValueWriter.plain(printing, Optional.empty(), null, TOPIC,
                THE_TOPIC));
        assertEquals(Printing.STAND_IN_RAW, QueryWriter.raw(printing, Optional.empty(), ".x", query));
        assertEquals("""
                print.not-writable - (topic): the topic cannot be written as a string
                print.not-writable f#0:query (text): the text of the query cannot be written as a raw literal""",
                Printed.diagnostics(printing.diagnostics()));
    }

    @Test
    void aLineBreakAtTheSeamIsALineBreakOnlyForARawLiteral() {
        Printing printing = new Printing();
        ValueWriter.plain(printing, Optional.empty(), null, TOPIC, THE_TOPIC);
        QueryWriter.raw(printing, Optional.empty(), "a\nb", StepAddress.of(F));
        assertEquals(List.of(PrintCodes.NOT_WRITABLE, PrintCodes.LINE_BREAK),
                printing.diagnostics().stream().map(Diagnostic::code).toList());
    }

    @Test
    void aStringHoldsEveryTextSoPlainTextIsAlwaysWritten() {
        Printing printing = new Printing();
        for (String text : List.of("a\nb", "a\r\nb\t", "\u0007 ${x}\"\\")) {
            ValueWriter.plain(printing, text, null, TOPIC, THE_TOPIC);
        }
        assertEquals(List.of(), printing.diagnostics());
    }

    @Test
    void whatTokensGivesAtTheSeamIsWhatIsPrinted() {
        Printing printing = new Printing();
        StringLiteral string = Tokens.string("plain").orElseThrow();
        RawLiteral raw = Tokens.raw(".x").orElseThrow();
        assertEquals(string, ValueWriter.plain(printing, Optional.of(string), null, TOPIC, THE_TOPIC));
        assertEquals(raw, QueryWriter.raw(printing, Optional.of(raw), ".x", StepAddress.of(F)));
        assertEquals(List.of(), printing.diagnostics());
    }

    @Test
    void aNextValueGivenTwiceInALoginIsADuplicateNext() {
        Login login = login(NEXT);
        Login twice = new Login(login.id(), List.of(login.requests().getFirst(), login.requests().getFirst()),
                login.headers());
        PrintResult result = SpecificationPrinter.print(withLogins(List.of(twice)));
        assertNull(result.text());
        assertEquals("print.duplicate-next auth api:requests[1]:next[0] (name): the next value 'n' is given twice in"
                + " the login 'api'; the text reads the next values of a login by name",
                Printed.diagnostics(result.diagnostics()));
    }

    @Test
    void aStartThatIsNotTheFirstFunctionIsPrintedFirst() {
        Specification model = withStart(Models.specification(Models.get(FIRST), Models.get(SECOND)), SECOND);
        String text = Printed.text(model, "start");
        assertTrue(text.indexOf("get " + SECOND) < text.indexOf("get " + FIRST), text);
        Printed.assertReadsBack(model, text, "start");
        assertEquals(List.of(SECOND, FIRST),
                List.copyOf(SpecificationReader.read(Printed.FILE, text).specification().functions().keySet()));
    }

    // a function id, a header, a part, a state entry, a query language and a call target that the text cannot name:
    // a header, a part and a state entry may be strings, which hold no control character
    private static Specification notNames() {
        List<Step> steps = List.of(new Store(new Template("k"), Map.of("e\n", VALUE)),
                new Next(NEXT, new LanguageQuery("body", ".", null, Map.of())),
                new io.descoped.dc.api.model.Call("f\ng", Map.of(), List.of()));
        return Models.specification(new Request("a b", Method.POST, Models.URL, null,
                Map.of("Content\tType", List.of(VALUE)), new Multipart(List.of(new Part("\u0000", null, VALUE,
                null))), null, List.of(), steps));
    }

    // a line break in an expression, in an expression of a template and in the text of a query; one in the text of a
    // template is an escape
    private static Specification lineBreaks() {
        return Models.specification(new Request(F, Method.GET, new Expression("a\nb"), null, Map.of("h",
                List.of(new Template("a\n${x\ny}"))), null, null, List.of(),
                List.of(new Next(NEXT, Models.jq(".\n")))));
    }

    private static Specification unbalanced() {
        return Models.specification(new Request(F, Method.GET, new Expression("a}b"), null, Map.of("h",
                List.of(new Template("x ${a"))), null, null, List.of(), List.of()));
    }

    // a next value of one name twice in one function, the second in an items block, and once in another function
    private static Specification duplicateNext() {
        return Models.specification(Models.get(F, new Next(NEXT, DOT), new Items(DOT, DOT, Map.of(),
                List.of(new Next(NEXT, DOT)))), Models.get("g", new Next(NEXT, DOT)));
    }

    private static Request retry(Duration every) {
        return new Request(F, Method.GET, Models.URL, null, Map.of(), null, new Retry(503, every), List.of(), List.of());
    }

    private static Request body(RequestBody body) {
        return new Request(F, Method.POST, Models.URL, null, Map.of(), body, null, List.of(), List.of());
    }

    // the login 'api' of one request, which gives the next value of the name
    private static Login login(String next) {
        return new Login("api", List.of(new LoginRequest(Method.POST, Models.URL, Map.of(), null, null, List.of(),
                List.of(new Next(next, DOT)), null)), Map.of("Authorization", List.of(VALUE)));
    }

    private static Specification withLogins(List<Login> logins) {
        Specification model = Models.specification(Models.get(F));
        return new Specification(model.id(), model.name(), model.topic(), model.entryLimit(), model.headers(),
                model.variables(), model.certificate(), model.identities(), logins, model.functions(), model.start());
    }

    private static JwtIdentity identity() {
        return new JwtIdentity("grant", "bundle", VALUE, VALUE, VALUE, VALUE, Map.<String, Value>of());
    }

    // items and each blocks nested in one another, the innermost with a console
    static Step nested(int depth) {
        Step step = new io.descoped.dc.api.model.Console();
        for (int i = 0; i < depth; i++) {
            step = i % 2 == 0 ? new Each(DOT, List.of(step)) : new Items(DOT, DOT, Map.of(), List.of(step));
        }
        return step;
    }

    private static Specification withStart(Specification model, String start) {
        return new Specification(model.id(), model.name(), model.topic(), model.entryLimit(), model.headers(),
                model.variables(), model.certificate(), model.identities(), model.logins(), model.functions(), start);
    }
}
