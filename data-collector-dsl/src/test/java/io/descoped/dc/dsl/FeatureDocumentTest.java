package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.FeatureTables;
import io.descoped.dc.dsl.language.Version;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A feature written as the JSON document tools read, and as the tables of its Markdown document: the file's name, the
 * members in their order, a member only a kind has, a text written as JSON, and a cell of a table. The documents of
 * dc's features are compared with the files in {@code docs/language} by the tests of data-collector-core, which see
 * every feature dc has.
 */
class FeatureDocumentTest {

    // a query language whose texts hold what JSON and Markdown escape
    private static final Feature LANGUAGE = Feature.queryLanguage("lines", new Version(1, 2), "lines query",
            "A query \"of\" lines\\paths,\ta tab and a \u0001 control.", new Feature.Queries("Text | more, *a* <b>.",
                    false, true, false), List.of(new DiagnosticCode("query.syntax", "A query it does not read.")));

    @Test
    void theNameOfTheFileIsTheFeatureAndItsVersion() {
        assertEquals("core-1.json", FeatureDocument.fileName(CoreFeature.FEATURE));
        assertEquals("api-1.json", FeatureDocument.fileName(ApiFeature.FEATURE));
        assertEquals("lines-1.2.json", FeatureDocument.fileName(LANGUAGE));
    }

    @Test
    void aQueryLanguageIsWrittenWithItsQueriesInAFixedLayout() {
        assertEquals("""
                {
                  "feature": "lines",
                  "version": "1.2",
                  "kind": "query-language",
                  "title": "lines query",
                  "meaning": "A query \\"of\\" lines\\\\paths,\\ta tab and a \\u0001 control.",
                  "blocks": [],
                  "slots": [],
                  "words": [
                    {
                      "word": "lines",
                      "in": "query",
                      "group": "query language",
                      "order": 0,
                      "follows": [
                        {"slot": "raw", "role": "the text of the lines query"},
                        {
                          "option": [
                            {"keyword": "with"},
                            {"sign": "{"},
                            {
                              "repeat": [
                                {"slot": "binding", "role": "a value of the run the query reads as $name"}
                              ],
                              "separator": ","
                            },
                            {"sign": "}"}
                          ]
                        }
                      ],
                      "required": false,
                      "repeats": true,
                      "excludes": [],
                      "default": null,
                      "meaning": "A query \\"of\\" lines\\\\paths,\\ta tab and a \\u0001 control.",
                      "codes": ["query.syntax"]
                    }
                  ],
                  "reserved": [],
                  "queries": {"gives": "Text | more, *a* <b>.", "readsInput": false, "takesBindings": true, "splits": false},
                  "codes": [
                    {"code": "query.syntax", "meaning": "A query it does not read."}
                  ]
                }
                """, FeatureDocument.json(LANGUAGE));
    }

    @Test
    void onlyAProviderOfFunctionsHasItsFunctionsAndOnlyAQueryLanguageItsQueries() {
        Feature functions = Feature.functions("sign", Version.of(1), "Signs.", List.of(new FeatureFunction("hmac",
                "Signs a text.", List.of(new FeatureFunction.Argument("text", "text", "the text")), "text")), List.of());
        String document = FeatureDocument.json(functions);
        assertTrue(document.contains("""
                  "functions": [
                    {
                      "name": "hmac",
                      "meaning": "Signs a text.",
                      "arguments": [
                        {"name": "text", "type": "text", "meaning": "the text"}
                      ],
                      "gives": "text"
                    }
                  ],
                """), document);
        assertFalse(document.contains("\"queries\""));
        for (Feature feature : List.of(CoreFeature.FEATURE, ApiFeature.FEATURE)) {
            assertFalse(FeatureDocument.json(feature).contains("\"queries\""), feature.name());
            assertFalse(FeatureDocument.json(feature).contains("\"functions\""), feature.name());
        }
        Version first = Version.of(1);
        assertThrows(IllegalArgumentException.class, () -> new Feature("q", first,
                Feature.Kind.QUERY_LANGUAGE, "q", "q", List.of(), null, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    @Test
    void aTableShowsATextAsItIs() {
        assertEquals("""
                | | |
                |---|---|
                | Reads | the document at hand: the response, an item or the element of an each |
                | Gives | Text \\| more, \\*a\\* &lt;b>. |
                | Bindings | yes: `with { name }`, read as `$name` |
                | Splits | no: it gives one value |
                """, FeatureTables.section("queries", LANGUAGE, BuiltIn.LANGUAGE));
        assertEquals("""
                | | |
                |---|---|
                | Feature | `lines` |
                | Version | 1.2 |
                | Kind | query-language |
                | Uses line | `uses lines 1.2` |
                | JSON document | [`lines-1.2.json`](lines-1.2.json) |
                """, FeatureTables.section("about", LANGUAGE, BuiltIn.LANGUAGE));
        assertTrue(FeatureTables.section("words", LANGUAGE, BuiltIn.LANGUAGE).contains("| `lines` | a query | `\"lines\" raw [ \"with\""
                + " \"{\" binding { \",\" binding } \"}\" ]` |  | A query \"of\" lines\\\\paths,\ta tab"));
        assertThrows(IllegalArgumentException.class, () -> FeatureTables.section("queries", CoreFeature.FEATURE, BuiltIn.LANGUAGE));
        assertThrows(IllegalArgumentException.class, () -> FeatureTables.section("blocks", LANGUAGE, BuiltIn.LANGUAGE));
        assertThrows(IllegalArgumentException.class, () -> FeatureTables.section("pictures", LANGUAGE, BuiltIn.LANGUAGE));
    }

    // a backtick in a text a table writes as code would end the code and break the table: it is refused
    @Test
    void aBacktickWhereATableWritesCodeIsRefused() {
        Feature backtick = Feature.queryLanguage("li`nes", Version.of(1), "lines query", "A query.",
                new Feature.Queries("Text.", false, false, true), List.of());
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> FeatureTables.section("words", backtick, BuiltIn.LANGUAGE));
        assertTrue(refused.getMessage().contains("cannot hold a backtick"), refused.getMessage());
        // in a cell of text a backtick is escaped
        assertTrue(FeatureTables.section("words", Feature.queryLanguage("lines", Version.of(1), "lines query",
                "A `query`.", new Feature.Queries("Text.", false, false, true), List.of()), BuiltIn.LANGUAGE)
                .contains("A \\`query\\`."));
    }
}
