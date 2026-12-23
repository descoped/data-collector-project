package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.model.api.QueryWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Tokens;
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
    private static final String STRING_NAME_RULE = " cannot be written: a name written as a string cannot be empty or"
            + " contain a control character";
    private static final String LINE_BREAK = " contains a line break, which no raw literal of the language can contain";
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
                        print.not-a-name a b#1:split (language): the query language 'body' is a term of a query in \
                        a specification, never the name of a language
                        print.not-a-name a b#2 (target): the function called 'fU+000Ag'%1$s""".formatted(NAME_RULE,
                        STRING_NAME_RULE)),
                new Case(PrintCodes.LINE_BREAK, lineBreaks(), """
                        print.line-break f (url): the URL of the function 'f'%1$s
                        print.line-break f (headers): the header 'h' has a value that%1$s
                        print.line-break f#0:split (text): the text of the query%1$s""".formatted(LINE_BREAK)),
                new Case(PrintCodes.INEXACT_DURATION, Models.specification(retry(Duration.ofNanos(1_500_000))),
                        "print.inexact-duration f:retry (every): the wait of the retry of the function 'f' is"
                                + " PT0.0015S, which no unit of the language (ms, s, m, h) expresses as a whole"
                                + " number"),
                new Case(PrintCodes.OUT_OF_RANGE, Models.specification(retry(Duration.ofSeconds(Long.MAX_VALUE,
                        1_000_000))), "print.out-of-range f:retry (every): the wait of the retry of the function 'f'"
                        + " is PT2562047788015215H30M7.001S, more milliseconds, its only exact unit, than the language"
                        + " writes"),
                new Case(PrintCodes.EMPTY_MULTIPART, Models.specification(body(new Multipart(List.of()))),
                        "print.empty-multipart f (body): the multipart body of the function 'f' has no part; a "
                                + "specification writes a multipart body as its part lines"),
                new Case(PrintCodes.NO_FUNCTION, new Specification("S", "s", Map.of("api", FeatureVersion.of(1)), new Template("t"), Map.of(), null,
                        List.of(), Map.of(), F), "print.no-function - (functions): the specification has no"
                        + " function; the specification text has at least one"),
                new Case(PrintCodes.UNKNOWN_START, withStart(Models.specification(Models.get(F)), "g"),
                        "print.unknown-start - (start): the start 'g' is not a function of the specification; a"
                                + " specification starts at its first function"),
                new Case(PrintCodes.DUPLICATE_LIMIT, withSource(new Source(Models.URL, Map.of(), null,
                        new Limits(null, null, null, List.of(420, 420), List.of(), null, List.of(), List.of()),
                        List.of(new LimitsFor(new Template("https://files.example.org"), new Limits(null, null, null,
                                List.of(), List.of(451, 451), null, List.of(), List.of()))), null)), """
                        print.duplicate-limit - (source.limits): the status 420 appears twice in busy when of the \
                        limits of the source; a specification names it once
                        print.duplicate-limit - (source.limitsFor[0]): the status 451 appears twice in blocked when of \
                        the limits for block 1 of the source; a specification names it once"""),
                new Case(PrintCodes.DUPLICATE_AUTH, withLogins(List.of(login(NEXT), login("m"))),
                        "print.duplicate-auth - (logins): the login 'api' appears twice; a specification names each"
                        + " login once, by its id"),
                new Case(PrintCodes.TOO_DEEP, Models.specification(Models.get(F, nested(65))), "print.too-deep f#0"
                        + ".0".repeat(64) + " (null): items and each blocks nest deeper than 64 here; a specification"
                        + " allows at most 64 in one another"),
                new Case(PrintCodes.NOT_IN_USES, withUses(Models.specification(Models.get(F, new Items(DOT, DOT,
                        Map.of(), List.of()))), Map.of("api", FeatureVersion.of(1))), "print.not-in-uses f#0:split"
                        + " (language): the model uses the feature jq, which its uses does not name: a specification"
                        + " names every feature it uses"),
                new Case(PrintCodes.NOT_IN_USES, withUses(Models.specification(Models.get(F)),
                        new java.util.TreeMap<>(Map.of("core", FeatureVersion.of(1), "api", FeatureVersion.of(1)))),
                        "print.not-in-uses - (uses): the uses of the model names the core, which a specification never"
                        + " names: every specification uses the core"),
                new Case(PrintCodes.NOT_IN_USES, withUses(Models.specification(Models.get(F)),
                        new java.util.TreeMap<>(Map.of("jq", FeatureVersion.of(1)))), "print.not-in-uses -"
                        + " (functions): the model uses the feature api, which its uses does not name: a specification"
                        + " names every feature it uses"),
                new Case(PrintCodes.NOT_IN_USES, withUses(withLogins(List.of(login(NEXT))),
                        new java.util.TreeMap<>(Map.of("api", FeatureVersion.of(1), "jq", FeatureVersion.of(1)))),
                        "print.not-in-uses auth api (id): the model uses the feature auth, which its uses does not"
                        + " name: a specification names every feature it uses"));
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
        // a next value given twice is a login's: aNextValueGivenTwiceInALoginIsADuplicateNext
        codes.add(PrintCodes.DUPLICATE_NEXT);
        // a connector's words are its tables': ConnectorTextTest.whatTheTablesCannotWriteIsReported
        codes.add(PrintCodes.NOT_IN_GRAMMAR);
        // the notes a draft prints are PrintNotesTest's: aLineEndOrACharacterThatDoesNotShowIsNoNote and
        // aPlaceTheModelDoesNotHaveIsNoNote
        codes.add(PrintCodes.NOTE_LINE);
        codes.add(PrintCodes.NOTE_PLACE);
        assertEquals(new TreeSet<>(PrintCodes.ALL), codes);
        assertEquals(PrintCodes.ALL.size(), Set.copyOf(PrintCodes.ALL).size());
    }

    // No model reaches print.not-writable today: Tokens.string gives a string for every text, and Tokens.raw gives
    // nothing only for a text with a line break. The fallback is tested at its seam, the methods that take what Tokens
    // gave, with the empty result a later lexer could give: it is a diagnostic, never the stand-in printed silently.
    @Test
    void aTextThatTokensCannotWriteForAnotherReasonIsNotWritable() {
        Printing printing = new Printing(BuiltIn.LANGUAGE);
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
        Printing printing = new Printing(BuiltIn.LANGUAGE);
        ValueWriter.plain(printing, Optional.empty(), null, TOPIC, THE_TOPIC);
        QueryWriter.raw(printing, Optional.empty(), "a\nb", StepAddress.of(F));
        assertEquals(List.of(PrintCodes.NOT_WRITABLE, PrintCodes.LINE_BREAK),
                printing.diagnostics().stream().map(Diagnostic::code).toList());
    }

    @Test
    void aStringHoldsEveryTextSoPlainTextIsAlwaysWritten() {
        Printing printing = new Printing(BuiltIn.LANGUAGE);
        for (String text : List.of("a\nb", "a\r\nb\t", "\u0007 ${x}\"\\")) {
            ValueWriter.plain(printing, text, null, TOPIC, THE_TOPIC);
        }
        assertEquals(List.of(), printing.diagnostics());
    }

    @Test
    void whatTokensGivesAtTheSeamIsWhatIsPrinted() {
        Printing printing = new Printing(BuiltIn.LANGUAGE);
        StringLiteral string = Tokens.string("plain").orElseThrow();
        RawLiteral raw = Tokens.raw(".x").orElseThrow();
        assertEquals(string, ValueWriter.plain(printing, Optional.of(string), null, TOPIC, THE_TOPIC));
        assertEquals(raw, QueryWriter.raw(printing, Optional.of(raw), ".x", StepAddress.of(F)));
        assertEquals(List.of(), printing.diagnostics());
    }

    @Test
    void aNextValueGivenTwiceInALoginIsADuplicateNext() {
        RequestLogin login = login(NEXT);
        Login twice = new RequestLogin(login.id(), List.of(login.requests().getFirst(), login.requests().getFirst()),
                login.headers(), List.of());
        PrintResult result = SpecificationPrinter.print(withLogins(List.of(twice)));
        assertNull(result.text());
        assertEquals("print.duplicate-next auth api:requests[1]:next[0] (name): the next value 'n' is given twice in"
                + " the login 'api'; the next values of a login are read by name",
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
        List<Step> steps = List.of(new StoreStep(new Template("k"), Map.of("e\n", VALUE)),
                new Items(new LanguageQuery("body", ".", null, Map.of()), DOT, Map.of(), List.of()),
                new io.descoped.dc.api.model.api.Call("f\ng", Map.of()));
        return Models.specification(new Request("a b", List.of(), Method.POST, Models.URL, null,
                null, null, Map.of("Content\tType", List.of(VALUE)), new Multipart(List.of(new Part("\u0000", null, VALUE,
                null))), null, List.of(), steps));
    }

    // a line break in the name of a setting, in a text argument of a call in a template and in the text of a query;
    // one in the text of a template is an escape
    private static Specification lineBreaks() {
        return Models.specification(new Request(F, List.of(), Method.GET, new Setting("a\nb"), null, null, null, Map.of("h",
                List.of(new Template("a\n${f.g('x\ny')}"))), null, null, List.of(),
                List.of(new Items(Models.jq(".\n"), DOT, Map.of(), List.of()))));
    }

    private static Request retry(Duration every) {
        return new Request(F, List.of(), Method.GET, Models.URL, null, null, null, Map.of(), null, new Retry(503, every),
                List.of(), List.of());
    }

    private static Request body(RequestBody body) {
        return new Request(F, List.of(), Method.POST, Models.URL, null, null, null, Map.of(), body, null, List.of(),
                List.of());
    }

    // the login 'api' of one request, which gives the next value of the name
    private static RequestLogin login(String next) {
        return new RequestLogin("api", List.of(new LoginRequest(Method.POST, Models.URL, null, Map.of(), null, null, null, List.of(),
                List.of(new Next(next, DOT)), null)), Map.of("Authorization", List.of(VALUE)), List.of());
    }

    private static Specification withLogins(List<Login> logins) {
        Specification model = Models.specification(Models.get(F));
        Map<String, FeatureVersion> uses = new java.util.TreeMap<>(model.uses());
        uses.put("auth", FeatureVersion.of(1));
        return new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(), model.source(),
                logins, model.functions(), model.start());
    }

    // items and each blocks nested in one another, the innermost with a store
    static Step nested(int depth) {
        Step step = new StoreStep(new Template("k"), Map.of());
        for (int i = 0; i < depth; i++) {
            step = i % 2 == 0 ? new Each(DOT, List.of(step)) : new Items(DOT, DOT, Map.of(), List.of(step));
        }
        return step;
    }

    private static Specification withUses(Specification model, Map<String, FeatureVersion> uses) {
        return new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(), model.source(),
                model.logins(), model.functions(), model.start());
    }

    private static Specification withSource(Source source) {
        Specification model = Models.specification(Models.get(F));
        return new Specification(model.id(), model.name(), model.uses(), model.topic(), model.parameters(), source,
                model.logins(), model.functions(), model.start());
    }

    private static Specification withStart(Specification model, String start) {
        return new Specification(model.id(), model.name(), model.uses(), model.topic(), model.parameters(), model.source(), model.logins(), model.functions(), start);
    }
}
