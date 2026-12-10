package io.descoped.dc.testkit.language;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The checker of JSON Schema the tests check the language's documents with: it holds each rule of
 * {@code feature.schema.json}, so a document that breaks one is refused, and it refuses a schema that uses a keyword
 * it does not hold.
 */
class JsonSchemaCheckTest {

    // the smallest document of a query language: one word, what its queries give, one code
    private static final String QUERY_LANGUAGE = """
            {
              "feature": "lines",
              "version": "1.2",
              "kind": "query-language",
              "title": "lines query",
              "meaning": "A query.",
              "blocks": [],
              "slots": [],
              "words": [
                {
                  "word": "lines",
                  "in": "query",
                  "group": "query language",
                  "order": 0,
                  "follows": [
                    {"slot": "raw", "role": "the text"},
                    {"option": [{"keyword": "with"}, {"sign": "{"}, {"repeat": [{"slot": "binding", "role": "b"}], "separator": ","}, {"sign": "}"}]}
                  ],
                  "required": false,
                  "repeats": true,
                  "excludes": [],
                  "default": null,
                  "meaning": "A query.",
                  "codes": ["query.syntax"]
                }
              ],
              "reserved": [],
              "queries": {"gives": "Text.", "readsInput": false, "takesBindings": true, "splits": true},
              "codes": [{"code": "query.syntax", "meaning": "A query the language does not read."}]
            }
            """;

    private static List<String> errors(String document) {
        return FeatureDocuments.schema().errors(document);
    }

    @Test
    void thatADocumentOfTheFormPasses() {
        assertEquals(List.of(), errors(QUERY_LANGUAGE));
    }

    @Test
    void thatADocumentThatBreaksARuleIsRefused() {
        List<String> broken = List.of(
                QUERY_LANGUAGE.replace("\"title\": \"lines query\",", ""),
                QUERY_LANGUAGE.replace("\"title\": \"lines query\",", "\"title\": \"lines query\", \"extra\": 1,"),
                QUERY_LANGUAGE.replace("\"1.2\"", "\"1.0\""),
                QUERY_LANGUAGE.replace("\"1.2\"", "1"),
                QUERY_LANGUAGE.replace("\"query-language\"", "\"plug-in\""),
                QUERY_LANGUAGE.replace("\"order\": 0", "\"order\": -1"),
                QUERY_LANGUAGE.replace("\"order\": 0", "\"order\": 0.5"),
                QUERY_LANGUAGE.replace("\"meaning\": \"A query.\",\n  \"blocks\"", "\"meaning\": \"\",\n  \"blocks\""),
                QUERY_LANGUAGE.replace("{\"keyword\": \"with\"}", "{\"keyword\": \"with\", \"sign\": \"=\"}"),
                QUERY_LANGUAGE.replace("{\"keyword\": \"with\"}", "{\"keyword\": \"1with\"}"),
                QUERY_LANGUAGE.replace("{\"sign\": \"{\"}", "{\"sign\": \";\"}"),
                QUERY_LANGUAGE.replace("[{\"slot\": \"binding\", \"role\": \"b\"}]", "[]"),
                QUERY_LANGUAGE.replace("[\"query.syntax\"]", "[\"Query.Syntax\"]"),
                QUERY_LANGUAGE.replace("\"reserved\": []", "\"reserved\": [\"a\", \"a\"]"),
                QUERY_LANGUAGE.replace("\"default\": null", "\"default\": 200"),
                QUERY_LANGUAGE.replace("  \"queries\": {\"gives\": \"Text.\", \"readsInput\": false,"
                        + " \"takesBindings\": true, \"splits\": true},\n", ""),
                QUERY_LANGUAGE.replace("\"query-language\"", "\"domain\""),
                QUERY_LANGUAGE.replace("\"reserved\": [],", "\"reserved\": [], \"functions\": [],"));
        for (String document : broken) {
            assertTrue(!errors(document).isEmpty(), document);
        }
    }

    @Test
    void thatAWrongTypeIsSaidWithItsPlace() {
        assertEquals(List.of("$.words[0].required: is not of the type \"boolean\""),
                errors(QUERY_LANGUAGE.replace("\"required\": false", "\"required\": \"no\"")));
    }

    @Test
    void thatASchemaWithAKeywordTheCheckerDoesNotHoldIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> JsonSchemaCheck.of("{\"type\": \"string\", \"format\": \"uri\"}"));
        assertThrows(IllegalArgumentException.class, () -> JsonSchemaCheck.of("{\"properties\": {\"a\": {\"maxLength\": 2}}}"));
        assertThrows(IllegalArgumentException.class, () -> JsonSchemaCheck.of("{\"$ref\": \"https://example.org/s.json\"}"));
        assertThrows(IllegalArgumentException.class, () -> JsonSchemaCheck.of("{\"$ref\": \"#/$defs/none\"}"));
        assertThrows(IllegalArgumentException.class, () -> JsonSchemaCheck.of("not json"));
    }
}
