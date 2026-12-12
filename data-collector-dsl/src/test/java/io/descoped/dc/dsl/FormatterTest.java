package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.Each;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The formatter: the documents are in its layout, so each formats to itself, byte for byte; each of them and the
 * file with a comment in every place formats to a text that reads back to the same tree, with every comment, and
 * formats to itself again ({@link FormatCheck}); each rule of the layout has a pair of golden files,
 * {@code src/test/resources/formatting/input/<rule>.dc} and its formatted text
 * {@code src/test/resources/formatting/output/<rule>.dc}, named for the rule's number and name in
 * {@code docs/language/core.md}; a text with names written as strings and the escapes of a string has its
 * pair too, {@code src/test/resources/strings/names-and-escapes.dc} and
 * {@code src/test/resources/formatting/output/names-and-escapes.dc}, and prints them as written; a text with mistakes
 * is not formatted; and the limits hold.
 */
class FormatterTest {

    private static final Path EVERY_PLACE = Texts.RESOURCES.resolve("comments/every-place.dc");
    private static final Path NAMES_AND_ESCAPES = Texts.RESOURCES.resolve("strings/names-and-escapes.dc");
    private static final Path FORMATTING = Texts.RESOURCES.resolve("formatting");
    private static final Path INPUT = FORMATTING.resolve("input");
    private static final Path OUTPUT = FORMATTING.resolve("output");

    static List<Path> rules() {
        return Texts.files(INPUT, ".dc");
    }

    /** The formatted text of a text without mistakes. */
    static String format(String text) {
        FormatResult result = SpecificationFormatter.format("test.dc", text);
        assertFalse(result.hasErrors(), () -> result.diagnostics().toString());
        return result.text();
    }

    @TestFactory
    Stream<DynamicTest> everyDocumentFormatsToItself() {
        return DocumentsTest.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document),
                () -> {
                    String text = Texts.read(document);
                    assertEquals(text, format(text));
                }));
    }

    @TestFactory
    Stream<DynamicTest> everyDocumentAndEveryPlaceFormatToTheSameTreeWithEveryComment() {
        List<Path> files = Stream.concat(DocumentsTest.documents().stream(), Stream.of(EVERY_PLACE)).toList();
        return files.stream().map(file -> DynamicTest.dynamicTest(Texts.name(file), () -> {
            String text = Texts.read(file);
            String formatted = FormatCheck.assertFormats(text, Texts.valid(text).tree());
            assertEquals(formatted, format(text));
        }));
    }

    @TestFactory
    Stream<DynamicTest> everyRuleFormatsItsInputToItsGoldenOutput() {
        return rules().stream().map(input -> DynamicTest.dynamicTest(Texts.name(input), () -> {
            String text = Texts.read(input);
            Texts.valid(text);
            Texts.assertGolden(format(text), OUTPUT.resolve(input.getFileName()));
        }));
    }

    @Test
    void theFileWithEveryPlaceFormatsToItsGoldenOutput() {
        String text = Texts.read(EVERY_PLACE);
        Texts.assertGolden(format(text), OUTPUT.resolve("every-place.dc"));
    }

    @Test
    void aTextWithStringNamesAndEscapesFormatsToItsGoldenOutputAsWritten() {
        String text = Texts.read(NAMES_AND_ESCAPES);
        Texts.valid(text);
        String formatted = format(text);
        Texts.assertGolden(formatted, OUTPUT.resolve("names-and-escapes.dc"));
        assertEquals(formatted, format(formatted));
        assertTrue(formatted.contains("  header \"X-Api.Version\" = \"1\"\n"), formatted);
        assertTrue(formatted.contains("\"line one\\nline two\\r\\n\\tindented\""), formatted);
    }

    // a crawl is a function like the others: one statement per line, a comment kept, and the same tree again
    @Test
    void aCrawlFormatsOneStatementPerLine() {
        String text = """
                specification SITE "Site" { uses api 1, crawl 1, auth 1 topic "site" source "https://www.example.no"
                  crawl site "/" { auth login within "/"   except "/logg-inn","/sok" // not the search
                  within "https://filer.example.no/" sitemaps from robots,"/sitemap-extra.xml"
                  keep html,pdf pages at most 5000 revisit after 7 days robots allow "/data/" } }
                """;
        String formatted = format(text);
        assertEquals("""
                specification SITE "Site" {
                  uses api 1, crawl 1, auth 1
                  topic "site"
                  source "https://www.example.no"

                  crawl site "/" {
                    auth login
                    within "/" except "/logg-inn", "/sok" // not the search
                    within "https://filer.example.no/"
                    sitemaps from robots, "/sitemap-extra.xml"
                    keep html, pdf
                    pages at most 5000
                    revisit after 7 days
                    robots allow "/data/"
                  }
                }
                """, formatted);
        assertEquals(formatted, FormatCheck.assertFormats(text, Texts.valid(text).tree()));
        assertEquals(formatted, format(formatted));
    }

    // a journey is a function like the others: its fetcher, its steps in the browser and its steps on the page, one
    // statement per line; a login from it stands on one line, or opens a block for its origins
    @Test
    void aJourneyFormatsOneStatementPerLine() {
        String text = """
                specification BANK "Bank" { uses api 1, journey 1, auth 1, css 1, browser 1 topic "bank"
                  source "https://www.example-bank.no" auth bank from login { for "https://api.example-bank.no" }
                  journey login "/logg-inn" { fetch with browser(engine = 'chromium') type css '#ssn'
                  from secret 'bank.ssn' click css 'button'   wait for url "/oversikt" up to 2m // the person approves
                  items css '.account' key css '.number' { store item } } }
                """;
        String formatted = format(text);
        assertEquals("""
                specification BANK "Bank" {
                  uses api 1, journey 1, auth 1, css 1, browser 1
                  topic "bank"
                  source "https://www.example-bank.no"
                  auth bank from login {
                    for "https://api.example-bank.no"
                  }

                  journey login "/logg-inn" {
                    fetch with browser(engine = 'chromium')
                    type css '#ssn' from secret 'bank.ssn'
                    click css 'button'
                    wait for url "/oversikt" up to 2m // the person approves
                    items css '.account' key css '.number' {
                      store item
                    }
                  }
                }
                """, formatted);
        assertEquals(formatted, FormatCheck.assertFormats(text, Texts.valid(text).tree()));
        assertEquals(formatted, format(formatted));
        String alone = formatted.replace("auth bank from login {\n    for \"https://api.example-bank.no\"\n  }",
                "auth bank from login");
        assertEquals(alone, format(alone));
        assertTrue(alone.contains("\n  auth bank from login\n"), alone);
    }

    // a journey by requests: each request opens a block of its lines, its next values and its wait, one per line, and
    // the steps that follow its requests stand one per line too
    @Test
    void aJourneyByRequestsFormatsOneStatementPerLine() {
        String text = """
                specification JOB "Job" { uses api 1, journey 1, jq 1 topic "job" source "https://api.example.no"
                  journey extract { post "/jobs" { accept 201 next jobId = jq '.id' } get "/jobs/${jobId}" {
                  next parts = jq '.parts' wait for jq '.status' = jq '"done"' every 5s up to 30m }
                  call batches(jobId = jobId) }
                  get batches(jobId) "/jobs/${jobId}/batches" { store batch } }
                """;
        String formatted = format(text);
        assertEquals("""
                specification JOB "Job" {
                  uses api 1, journey 1, jq 1
                  topic "job"
                  source "https://api.example.no"

                  journey extract {
                    post "/jobs" {
                      accept 201
                      next jobId = jq '.id'
                    }
                    get "/jobs/${jobId}" {
                      next parts = jq '.parts'
                      wait for jq '.status' = jq '"done"' every 5s up to 30m
                    }
                    call batches(jobId = jobId)
                  }

                  get batches(jobId) "/jobs/${jobId}/batches" {
                    store batch
                  }
                }
                """, formatted);
        assertEquals(formatted, FormatCheck.assertFormats(text, Texts.valid(text).tree()));
        assertEquals(formatted, format(formatted));
    }

    @Test
    void theRulesInTheDocumentEachHaveTheirGoldenFiles() {
        Matcher matcher = Pattern.compile("(?m)^(\\d+)\\. \\*\\*([^*]+)\\.\\*\\*").matcher(formattingSection());
        List<String> expected = matcher.results().map(rule -> "%02d-%s".formatted(Integer.parseInt(rule.group(1)),
                rule.group(2).toLowerCase(Locale.ROOT).replace(' ', '-'))).toList();
        assertEquals(14, expected.size());
        assertEquals(expected, rules().stream().map(Texts::name).toList());
        assertTrue(expected.stream().allMatch(name -> Files.isRegularFile(OUTPUT.resolve(name + ".dc"))));
    }

    @Test
    void theExampleInTheDocumentFormatsAsShown() {
        String[] blocks = formattingSection().split("Before and after", 2)[1].split("```");
        // each block after its fence's line, which names the language
        String before = blocks[1].substring(blocks[1].indexOf('\n') + 1);
        String after = blocks[3].substring(blocks[3].indexOf('\n') + 1);
        assertEquals(after, format(before));
    }

    private static String formattingSection() {
        try {
            String document = Files.readString(GrammarTest.repository().resolve(GrammarTest.CORE));
            return document.split("## Formatting", 2)[1].split("\n## ", 2)[0];
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aTextWithMistakesGivesItsDiagnosticsAndNoText() {
        for (String name : List.of("trial-01-missing-closing-brace", "trial-10-two-mistakes", "lex-unclosed-string",
                "header-out-of-order", "file-only-comments")) {
            String text = Texts.read(Texts.DIAGNOSTICS.resolve(name + ".dc"));
            FormatResult result = SpecificationFormatter.format(name + ".dc", text);
            assertTrue(result.hasErrors(), name);
            assertNull(result.text(), name);
            assertEquals(SpecificationParser.parse(name + ".dc", text).diagnostics(), result.diagnostics(), name);
        }
    }

    @Test
    void aResultHasEitherATextOrMistakes() {
        List<SyntaxDiagnostic> none = List.of();
        assertThrows(IllegalArgumentException.class, () -> new FormatResult(null, none));
        SyntaxDiagnostic mistake = SpecificationParser.parse("x.dc", "").diagnostics().getFirst();
        List<SyntaxDiagnostic> one = List.of(mistake);
        assertThrows(IllegalArgumentException.class, () -> new FormatResult("text", one));
    }

    @Test
    void aTreeThatLacksAPartIsRefused() {
        Specification specification = Texts.valid("specification S \"s\" { uses api 1 topic \"t\" get f \"u\" {} }")
                .tree().specification();
        Request request = (Request) specification.functions().getFirst();
        Request withoutUrl = new Request(request.span(), request.trivia(), request.method(), request.name(),
                request.parameters(), null, request.lines(), request.steps(), request.close());
        Specification broken = new Specification(specification.span(), specification.trivia(), specification.id(),
                specification.name(), specification.uses(), specification.headers(), List.of(withoutUrl),
                specification.close());
        SpecificationFile file = new SpecificationFile(new Span(0, 0, 1, 1), broken, Leading.NONE);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> SpecificationFormatter.format(file));
        assertEquals("the tree lacks the URL of a request: only a tree without mistakes is printed",
                refused.getMessage());
        SpecificationFile empty = new SpecificationFile(new Span(0, 0, 1, 1), null, Leading.NONE);
        assertThrows(IllegalArgumentException.class, () -> SpecificationFormatter.format(empty));
    }

    @Test
    void aTreeNestedDeeperThanTheParserAllowsIsRefused() {
        Specification specification = Texts.valid("specification S \"s\" { uses api 1 topic \"t\""
                + " get f \"u\" { each body {} } }").tree().specification();
        Request request = (Request) specification.functions().getFirst();
        Each each = (Each) request.steps().getFirst();
        Step step = each;
        for (int i = 1; i <= SpecificationParser.MAX_NESTING; i++) {
            step = new Each(each.span(), each.trivia(), each.query(), List.of(step), each.close());
        }
        Request deep = new Request(request.span(), request.trivia(), request.method(), request.name(),
                request.parameters(), request.url(), request.lines(), List.of(step), request.close());
        SpecificationFile file = new SpecificationFile(new Span(0, 0, 1, 1), new Specification(specification.span(),
                specification.trivia(), specification.id(), specification.name(), specification.uses(),
                specification.headers(), List.of(deep), specification.close()), Leading.NONE);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> SpecificationFormatter.format(file));
        assertEquals("the tree nests items and each blocks deeper than 64", refused.getMessage());
    }

    // ---- limits

    @Test
    @Timeout(60)
    void aTwoMegabyteTextFormats() {
        StringBuilder text = new StringBuilder("""
                specification LARGE "Large" {
                  uses api 1, jq 1, regex 1
                  topic "large"

                """);
        for (int i = 0; text.length() < 2 * 1024 * 1024; i++) {
            text.append("  // function ").append(i).append('\n')
                    .append("  feed f").append(i).append(" \"https://example.org/items/").append(i)
                    .append("?page=${page}\" {\n")
                    .append("    header Authorization = \"Bearer ${accessToken}\"\n")
                    .append("    start page = 1\n")
                    .append("    items jq '.items[]' key jq '.id' | regex '[0-9]+' {\n")
                    .append("      store entry with {\n        index = ").append(i).append("\n      }\n")
                    .append("      call f").append(i + 1).append("(\n        id = jq '.id',\n        all = body\n")
                    .append("      )\n")
                    .append("    }\n    next page = jq '.next' + 1\n  }\n\n");
        }
        text.setLength(text.length() - 1);
        String large = text.append("}\n").toString();
        assertEquals(large, format(large));
    }

    @Test
    void sixtyFourNestedBlocksFormat() {
        StringBuilder text = new StringBuilder("""
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"

                  get f "u" {
                """);
        int depth = SpecificationParser.MAX_NESTING;
        for (int i = 0; i < depth; i++) {
            text.append("  ".repeat(i + 2)).append(i % 2 == 0 ? "items body key body {\n" : "each jq '.a' {\n");
        }
        for (int i = depth - 1; i >= 0; i--) {
            text.append("  ".repeat(i + 2)).append("}\n");
        }
        String nested = text.append("  }\n}\n").toString();
        assertEquals(nested, format(nested));
    }
}
