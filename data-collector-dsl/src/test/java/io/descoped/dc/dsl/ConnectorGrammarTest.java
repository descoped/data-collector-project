package io.descoped.dc.dsl;

import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.connector.ConnectorFunction;
import io.descoped.dc.dsl.connector.Piece;
import io.descoped.dc.dsl.connector.WordLine;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Part;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.language.WordBuilder;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static io.descoped.dc.dsl.language.Part.choice;
import static io.descoped.dc.dsl.language.Part.keyword;
import static io.descoped.dc.dsl.language.Part.named;
import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.option;
import static io.descoped.dc.dsl.language.Part.repeat;
import static io.descoped.dc.dsl.language.Part.sign;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One grammar reads every connector by its tables: a made-up connector, {@code catalog 1}, with a word of every kind
 * of part, its own blocks, words that are other features' words or kept for later (a connector's words are scoped to
 * its blocks), and the login line it takes from {@code auth}. A text of it reads, prints back as written, keeps its
 * comments, and recovers from a mistake; a text that does not name it reads as if the language did not have it.
 */
class ConnectorGrammarTest {

    static final String CATALOG = "catalog";
    static final String SHELF = "catalog-shelf";

    /** The made-up connector, in a version: its word {@code every} came in its minor 1. */
    static Feature catalog(Version version) {
        List<Block> blocks = List.of(
                new Block(CATALOG, "the catalog", "What a catalog's function reads.", List.of("the login",
                        "the shelves", "the content"), "shelves", List.of()),
                new Block(SHELF, "the shelf", "What is read of a shelf.", List.of("the lines"), null, List.of()));
        List<Word> words = List.of(
                WordBuilder.word("shelves", CATALOG, "shelves", 1)
                        .follows(choice(List.of(keyword("all")), List.of(repeat(named("shelf", "string",
                                "a shelf")))), opens(SHELF))
                        .means("The shelves read, and what of them.").build(),
                WordBuilder.word("books", SHELF, "line", 0).once()
                        .follows(choice(List.of(keyword("all")), List.of(repeat(named("book", "data-name",
                                "a book")))))
                        .byDefault("all").means("The books of a shelf that are read.").build(),
                // the words of other features, and a word kept for later, are a connector's own in its blocks
                WordBuilder.word("pages", SHELF, "line", 0).once().means("The pages of the books are read too.")
                        .build(),
                WordBuilder.word("get", SHELF, "line", 0).follows(named("path", "value", "a path"))
                        .means("A path read besides.").build(),
                WordBuilder.word("files", CATALOG, "content", 2).once()
                        .follows(choice(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                                named("most", "number", "the most megabytes"), keyword("MB"))))
                        .byDefault("up to 250 MB").means("Which files' content is stored.")
                        .codes("catalog.out-of-range").build(),
                WordBuilder.word("every", CATALOG, "content", 2).once()
                        .follows(named("period", "duration", "how often"), option(keyword("from"),
                                named("start", "name", "a parameter")))
                        .since(1).means("How often the catalog is read again.").build(),
                WordBuilder.word("tag", CATALOG, "content", 2)
                        .follows(sign("("), named("tag", "value", "a tag"), sign(")"))
                        .means("A tag the catalog's requests send.").build(),
                WordBuilder.word("if", CATALOG, "content", 2).follows(named("when", "name", "a condition"))
                        .means("A condition, a word kept for later elsewhere.").build());
        return Feature.connector(CATALOG, version, "The catalog", "Reads a made-up catalog of books.",
                List.of("api", "auth"), blocks, words, List.of(AuthFeature.loginOf(CATALOG, 0)),
                List.of(new DiagnosticCode("catalog.out-of-range", "A number out of its range.")));
    }

    static Language with(Feature... connectors) {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.addAll(List.of(connectors));
        return new Language(features);
    }

    static final Language LANGUAGE = with(catalog(new Version(1, 1)));

    static final String TEXT = """
            specification CATALOG "Collect a catalog" {
              uses api 1, auth 1, catalog 1.1
              topic "catalog"

              auth library oauth {
                issuer "https://login.example.org/"
                grant jwt bearer
              }

              // the catalog, read every hour
              catalog books {
                auth library
                shelves "fiction", "history" {
                  books "Dune", war-and-peace
                  pages
                  get "/extra" // also read
                }
                shelves all {
                }
                files up to 100 MB
                every 1h from start
                tag(setting 'catalog.tag')
                if ready
              }
            }
            """;

    private static List<String> codes(String text, Language language) {
        return SpecificationParser.parse("t.dc", text, language).diagnostics().stream().map(SyntaxDiagnostic::code)
                .toList();
    }

    @Test
    void aConnectorIsReadByItsTables() {
        ParseResult result = SpecificationParser.parse("t.dc", TEXT, LANGUAGE);
        assertEquals(List.of(), result.diagnostics());
        ConnectorFunction catalog = assertInstanceOf(ConnectorFunction.class,
                result.tree().specification().functions().getFirst());
        assertEquals(CATALOG, catalog.feature().text());
        assertEquals("books", catalog.name().text());
        assertEquals("library", assertInstanceOf(RequestAuth.class, catalog.lines().getFirst()).name().text());

        WordLine shelves = assertInstanceOf(WordLine.class, catalog.lines().get(1));
        assertEquals("shelves", shelves.word().text());
        assertEquals(3, shelves.pieces().size(), "two shelves and the comma between them");
        assertEquals("shelf", ((Piece.Filled) shelves.pieces().getFirst()).slot());
        assertInstanceOf(StringLiteral.class, ((Piece.Filled) shelves.pieces().getFirst()).value());
        assertEquals(",", ((Piece.Sign) shelves.pieces().get(1)).sign());
        List<String> inShelf = shelves.block().lines().stream().map(line -> ((WordLine) line).word().text()).toList();
        assertEquals(List.of("books", "pages", "get"), inShelf);
        WordLine books = (WordLine) shelves.block().lines().getFirst();
        assertEquals("war-and-peace", ((Name) ((Piece.Filled) books.pieces().get(2)).value()).text());
        WordLine all = (WordLine) catalog.lines().get(2);
        assertEquals("all", ((Piece.Keyword) all.pieces().getFirst()).word());
        assertEquals(List.of(), all.block().lines());

        WordLine files = (WordLine) catalog.lines().get(3);
        assertEquals(100, ((IntegerLiteral) ((Piece.Filled) files.pieces().get(2)).value()).value());
        WordLine every = (WordLine) catalog.lines().get(4);
        assertEquals("1h", ((DurationLiteral) ((Piece.Filled) every.pieces().getFirst()).value()).written());
        assertEquals("from", ((Piece.Keyword) every.pieces().get(1)).word());
        WordLine tag = (WordLine) catalog.lines().get(5);
        assertInstanceOf(SettingValue.class, ((Piece.Filled) tag.pieces().get(1)).value());
        assertNull(tag.block());
    }

    @Test
    void aConnectorPrintsBackAsWrittenWithItsComments() {
        ParseResult result = SpecificationParser.parse("t.dc", TEXT, LANGUAGE);
        assertEquals(TEXT, SpecificationFormatter.format("t.dc", TEXT, LANGUAGE).text());
        assertEquals(TEXT, SpecificationFormatter.format(result.tree()));
        assertEquals(TokenWalk.lex(TEXT), TokenWalk.walk(result.tree()));
        String untidy = TEXT.replace("tag(setting 'catalog.tag')", "tag (  setting 'catalog.tag' )")
                .replace("\"fiction\", \"history\"", "\"fiction\" ,\"history\"");
        assertEquals(TEXT, SpecificationFormatter.format("t.dc", untidy, LANGUAGE).text());
    }

    // a connector's words stand in its blocks alone: there a function word, a word of another feature or a word kept
    // for later is the connector's, and a misspelt line is told what may stand, and skipped
    @Test
    void aMistakeInAConnectorIsReportedAndTheRestIsRead() {
        String misspelt = TEXT.replace("    files up to 100 MB", "    filez up to 100 MB");
        List<SyntaxDiagnostic> diagnostics = SpecificationParser.parse("t.dc", misspelt, LANGUAGE).diagnostics();
        assertEquals(List.of(SyntaxCodes.EXPECTED), diagnostics.stream().map(SyntaxDiagnostic::code).toList());
        assertTrue(diagnostics.getFirst().message().startsWith("expected shelves, a content (files, every, tag, if) or '}'"),
                diagnostics.getFirst().message());
        assertEquals(List.of(), codes(TEXT.replace("    auth library\n", ""), LANGUAGE),
                "the login is not required by the table, the shelves are");
        assertEquals(List.of(SyntaxCodes.MISSING), codes(TEXT.replace("""
                    shelves all {
                    }
                """, "").replace("""
                    shelves "fiction", "history" {
                      books "Dune", war-and-peace
                      pages
                      get "/extra" // also read
                    }
                """, ""), LANGUAGE));
        assertEquals(List.of(SyntaxCodes.OUT_OF_ORDER), codes(TEXT.replace("    auth library\n", "")
                .replace("    if ready\n", "    if ready\n    auth library\n"), LANGUAGE));
        assertEquals(List.of(SyntaxCodes.EXPECTED), codes(TEXT.replace("files up to 100 MB", "files up 100 MB"),
                LANGUAGE));
        assertEquals(List.of(SyntaxCodes.EXPECTED), codes(TEXT.replace("files up to 100 MB", "files some"),
                LANGUAGE));
        // a block left open takes the lines after it, which are not its words, and ends at the end of the file
        assertTrue(codes(TEXT.replace("""
                    }
                    shelves all {
                """, """
                    shelves all {
                """), LANGUAGE).contains(SyntaxCodes.UNCLOSED_BLOCK));
    }

    @Test
    void theUsesLineNamesTheConnectorInAVersionThatHasItsWords() {
        // not named: reported at the function, which is skipped with its block
        List<SyntaxDiagnostic> notNamed = SpecificationParser.parse("t.dc",
                TEXT.replace(", catalog 1.1", ""), LANGUAGE).diagnostics();
        assertEquals(List.of(SpecCodes.NOT_IN_USES), notNamed.stream().map(SyntaxDiagnostic::code).toList());
        assertEquals("'catalog' is a keyword of the feature catalog, which the uses line does not name: a specification"
                + " names every feature it uses there, such as uses catalog 1.1", notNamed.getFirst().message());
        assertEquals(11, notNamed.getFirst().span().line());
        // named, and the language does not have it: reported once, and skipped
        List<SyntaxDiagnostic> unknown = SpecificationParser.parse("t.dc",
                TEXT.replace("  topic \"catalog\"\n", "  topic \"catalog\"\n\n  catalog more {\n  }\n"),
                BuiltIn.LANGUAGE).diagnostics();
        assertEquals(List.of(SpecCodes.UNKNOWN_FEATURE), unknown.stream().map(SyntaxDiagnostic::code).toList());
        assertEquals("the uses line names the feature catalog, which the language does not have, so its lines are"
                + " not parsed: it has no connector", unknown.getFirst().message());
        // a version the language does not read: reported at the uses line, and its lines are not read
        assertEquals(List.of(SpecCodes.UNKNOWN_VERSION), codes(TEXT.replace("catalog 1.1", "catalog 2"), LANGUAGE));
        assertEquals(List.of(SpecCodes.UNKNOWN_VERSION), codes(TEXT.replace("catalog 1.1", "catalog 1.2"),
                LANGUAGE));
        // a word of a later minor than the line names
        List<SyntaxDiagnostic> later = SpecificationParser.parse("t.dc", TEXT.replace("catalog 1.1", "catalog 1"),
                LANGUAGE).diagnostics();
        assertEquals(List.of(SpecCodes.LATER_WORD), later.stream().map(SyntaxDiagnostic::code).toList());
        assertTrue(later.getFirst().message().startsWith("'every' is a keyword of catalog 1.1"),
                later.getFirst().message());
        // the login it takes is auth's
        assertEquals(List.of(SpecCodes.NOT_IN_USES), codes(TEXT.replace("uses api 1, auth 1,", "uses api 1,")
                .replace("""
                  auth library oauth {
                    issuer "https://login.example.org/"
                    grant jwt bearer
                  }

                """, ""), LANGUAGE));
    }

    // a connector changes nothing in a text that does not name it: its name is a name there, in a query too
    @TestFactory
    Stream<DynamicTest> aTextThatDoesNotNameTheConnectorReadsAsWithoutIt() {
        String asName = """
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"

                  feed catalog "/f" {
                    start catalog = 1
                    items jq '.a' key jq '.id' {
                      store catalog
                    }
                    next catalog = catalog + 1
                  }
                }
                """;
        List<String> texts = new ArrayList<>(Texts.documents().stream().map(Texts::read).toList());
        texts.add(asName);
        return texts.stream().map(text -> DynamicTest.dynamicTest(text.lines().findFirst().orElseThrow(), () -> {
            ParseResult without = SpecificationParser.parse("t.dc", text);
            ParseResult with = SpecificationParser.parse("t.dc", text, LANGUAGE);
            assertEquals(List.of(), with.diagnostics());
            assertEquals(without.tree(), with.tree());
        }));
    }

    @Test
    void theDocumentOfAConnectorHasItsKindItsFunctionWordAndItsSlotsNames() {
        Feature catalog = catalog(new Version(1, 1));
        assertEquals(Feature.Kind.CONNECTOR, catalog.kind());
        Word function = catalog.words().getFirst();
        assertEquals(CATALOG, function.word());
        assertEquals("specification", function.in());
        assertEquals(List.of(Part.slot("name", "the function id"), Part.opens(CATALOG)), function.follows());
        String json = FeatureDocument.json(catalog);
        assertTrue(json.contains("\"kind\": \"connector\""), json);
        assertTrue(json.contains("\"name\": \"shelf\""), json);
        assertTrue(BuiltIn.LANGUAGE.features().stream().flatMap(feature -> feature.words().stream())
                        .flatMap(builtIn -> builtIn.follows().stream())
                        .noneMatch(part -> part instanceof Part.Slot(_, _, var name) && name != null),
                "the slots of a built-in feature have no names");
        assertEquals(CATALOG, LANGUAGE.ownerOf(CATALOG).name());
        assertNull(LANGUAGE.ownerOf("shelves"), "a connector's own words are not words of the language");
        assertFalse(LANGUAGE.taken("shelves"));
        assertTrue(LANGUAGE.taken(CATALOG));
    }
}
