package io.descoped.dc.testkit.language;

import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryLanguage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.MultipleFailuresError;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The documents of a plug-in's feature as an author meets them: a new feature gets all three in one run, with the
 * front matter of its reference, and a feature named as one every server of dc has is refused, whether the name is a
 * query language of dc's core or a plug-in the image ships.
 */
class FeatureDocumentsTest {

    @Test
    void aNewFeatureGetsEveryDocumentInOneRun(@TempDir Path docs) throws Exception {
        FeatureDocuments documents = FeatureDocuments.of(new Language("lines")).in(docs);

        MultipleFailuresError failed = assertThrows(MultipleFailuresError.class, documents::assertWritten);

        assertEquals(3, failed.getFailures().size(), failed.getMessage());
        assertTrue(Files.exists(docs.resolve("lines-1.json")));
        assertTrue(Files.exists(docs.resolve("lines.tmLanguage.json")));
        String reference = read(docs.resolve("lines.md"));
        assertTrue(reference.startsWith("""
                ---
                title: "lines 1"
                description: >-
                  A made-up language.
                ---

                # lines 1: lines query
                """), reference);

        MultipleFailuresError shape = assertThrows(MultipleFailuresError.class, documents::assertWritten);
        assertTrue(shape.getMessage().contains("opens with ## An example"), shape.getMessage());

        Files.writeString(docs.resolve("lines.md"), reference.replace("# lines 1: lines query\n", """
                # lines 1: lines query

                ## An example

                ```dc
                specification Lines "lines" {
                  uses api 1, lines 1
                }
                ```

                ## Grammar

                ```ebnf
                term = "lines" raw ;
                ```
                """), StandardCharsets.UTF_8);
        documents.assertWritten();
    }

    @Test
    void aReferenceWithoutFrontMatterIsRefused(@TempDir Path docs) throws Exception {
        FeatureDocuments documents = FeatureDocuments.of(new Language("lines")).in(docs);
        assertThrows(MultipleFailuresError.class, documents::assertWritten);
        Path reference = docs.resolve("lines.md");
        String text = read(reference);
        Files.writeString(reference, text.substring(text.indexOf("# lines 1")), StandardCharsets.UTF_8);

        AssertionFailedError failed = assertThrows(AssertionFailedError.class, documents::assertMarkdown);
        assertTrue(failed.getMessage().contains("no front matter"), failed.getMessage());
    }

    // the name of a query language of dc's core, of a plug-in the image ships, and of a built-in feature
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            regex | regex 1 has the name of a built-in feature of every dc server
            css   | css 1 has the name of a built-in feature of every dc server
            crawl | cannot be loaded alongside dc's features
            """)
    void theNameOfAFeatureOfDcIsRefused(String name, String refusal, @TempDir Path docs) {
        FeatureDocuments documents = FeatureDocuments.of(new Language(name)).in(docs);
        AssertionFailedError failed = assertThrows(AssertionFailedError.class, documents::assertJson);
        assertTrue(failed.getMessage().contains(refusal), failed.getMessage());
    }

    // the server refuses a fetcher named http, dc's own: the author's tests must show the same refusal
    @Test
    void aFetcherNamedHttpIsRefused() {
        IllegalStateException failed = assertThrows(IllegalStateException.class,
                () -> FeatureDocuments.of(new Fetcher("http")));
        assertTrue(failed.getMessage().contains("dc's own fetcher"), failed.getMessage());
    }

    @Test
    void dcsFeaturesAreNamedOnce() {
        assertEquals(List.of("jq", "xpath", "regex", "css", "browser", "sharepoint"),
                List.copyOf(FeatureDocuments.dcFeatures().keySet()));
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // a fetcher whose name the test chooses
    private record Fetcher(String name) implements FetcherProvider {

        @Override
        public FeatureVersion version() {
            return new FeatureVersion(1, 0);
        }

        @Override
        public String meaning() {
            return "A made-up fetcher.";
        }

        @Override
        public List<FetcherOption> options() {
            return List.of();
        }

        @Override
        public io.descoped.dc.api.fetch.Fetcher open(FetcherContext context) {
            throw new UnsupportedOperationException();
        }
    }

    // a query language whose name the test chooses, as a copy of the template renamed
    private record Language(String name) implements QueryLanguage {

        @Override
        public String title() {
            return "lines query";
        }

        @Override
        public FeatureVersion version() {
            return new FeatureVersion(1, 0);
        }

        @Override
        public String meaning() {
            return "A made-up language.";
        }

        @Override
        public String gives() {
            return "Each line.";
        }

        @Override
        public boolean readsInput() {
            return false;
        }

        @Override
        public boolean takesBindings() {
            return false;
        }

        @Override
        public boolean splits() {
            return true;
        }

        @Override
        public CompiledQuery compile(String text) {
            return new CompiledQuery() {
                @Override
                public List<?> split(Object document, List<QueryBinding> bindings) {
                    return List.of();
                }

                @Override
                public Object value(Object document, List<QueryBinding> bindings) {
                    return null;
                }
            };
        }

        @Override
        public boolean isItem(Object document) {
            return document instanceof String;
        }

        @Override
        public Object parse(byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }

        @Override
        public byte[] serialize(Object item) {
            return ((String) item).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public String contentType() {
            return "text/plain";
        }
    }
}
