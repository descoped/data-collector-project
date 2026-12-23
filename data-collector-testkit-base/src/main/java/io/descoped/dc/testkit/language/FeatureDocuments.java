package io.descoped.dc.testkit.language;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.FeatureTables;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.TextMateGrammar;
import io.descoped.dc.dsl.model.ProvidedFeatures;
import io.descoped.dc.testkit.golden.Golden;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The documents of a plug-in's feature, which the plug-in keeps in its own folder of documents, {@code docs} of its
 * module ({@link #DIRECTORY}), written from its own tables by the tools dc writes its own documents with:
 * <ul>
 *     <li>{@code <name>-<version>.json}, the JSON document tools read, in the form of the schema of every feature's
 *     ({@link #schema()});</li>
 *     <li>{@code <name>.md}, its reference, whose tables are written from the feature and whose text around them
 *     the author writes, starting with the front matter (a {@code title} and a {@code description}) that the
 *     documentation site reads, which shows the reference of each plug-in of {@code plugins/} under "Extension
 *     languages"; a feature that has none yet gets one with its front matter and every table in its place, to
 *     write around;</li>
 *     <li>{@code <name>.tmLanguage.json}, its own TextMate grammar, which an editor or a highlighter adds beside
 *     dc's ({@code dc.tmLanguage.json}) to colour what the feature adds.</li>
 * </ul>
 * Each is a golden file ({@link Golden}): {@code -Dgolden.update=true} writes them. A plug-in's test checks them in one
 * call:
 * <pre>{@code
 * @Test
 * void theDocumentsAreWrittenFromTheTables() {
 *     FeatureDocuments.of(new CssLanguage()).assertWritten();
 * }
 * }</pre>
 * The feature must also stand beside dc's features as one language: a word or a name of the built-in features is
 * refused, and so is the name of a feature every server of dc has besides them ({@link #dcFeatures()}: core's query
 * languages and the plug-ins the image ships), which a server would refuse to load beside it.
 */
public final class FeatureDocuments {

    /**
     * The folder of a plug-in's documents, from its module's folder, where its tests run.
     */
    public static final Path DIRECTORY = Path.of("docs");

    private static final String SCHEMA = "feature.schema.json";

    // the features every server of dc has besides the built-in ones, by name, each with the class of its provider,
    // which the tests of data-collector-server hold to what the server has
    private static final Map<String, String> DC_FEATURES = dcFeaturesInOrder();

    private final Feature feature;
    private final Path directory;
    private final String provider;

    private FeatureDocuments(Feature feature, Path directory, Object provider) {
        this(feature, directory, provider.getClass().getName());
    }

    private FeatureDocuments(Feature feature, Path directory, String provider) {
        this.feature = Objects.requireNonNull(feature, "feature");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.provider = Objects.requireNonNull(provider, "provider");
    }

    private static Map<String, String> dcFeaturesInOrder() {
        Map<String, String> features = new LinkedHashMap<>();
        features.put("jq", "io.descoped.dc.core.query.JqLanguage");
        features.put("xpath", "io.descoped.dc.core.query.XPathLanguage");
        features.put("regex", "io.descoped.dc.core.query.RegexLanguage");
        features.put("css", "io.descoped.dc.query.css.CssLanguage");
        features.put("browser", "io.descoped.dc.fetch.browser.BrowserFetcherProvider");
        features.put("sharepoint", "io.descoped.dc.connector.sharepoint.SharePointConnector");
        return Collections.unmodifiableMap(features);
    }

    /**
     * The features every server of dc has besides the built-in ones of the language: the query languages of dc's core
     * ({@code jq}, {@code xpath}, {@code regex}) and the plug-ins the server image ships with a feature
     * ({@code css}, {@code browser}, {@code sharepoint}), by name, each with the class name of its provider. A
     * plug-in's feature takes none of these names: a server would refuse to load it beside them.
     *
     * @return the names, each with the class name of the provider that gives it, in a fixed order
     */
    public static Map<String, String> dcFeatures() {
        return DC_FEATURES;
    }

    /**
     * The documents of a query language.
     *
     * @param language the query language
     * @return its documents, in {@link #DIRECTORY}
     */
    public static FeatureDocuments of(QueryLanguage language) {
        return new FeatureDocuments(ProvidedFeatures.of(language), DIRECTORY, language);
    }

    /**
     * The documents of a function provider.
     *
     * @param provider the provider
     * @return its documents, in {@link #DIRECTORY}
     */
    public static FeatureDocuments of(FunctionProvider provider) {
        return new FeatureDocuments(ProvidedFeatures.of(provider), DIRECTORY, provider);
    }

    /**
     * The documents of a signer provider.
     *
     * @param provider the provider
     * @return its documents, in {@link #DIRECTORY}
     */
    public static FeatureDocuments of(SignerProvider provider) {
        return new FeatureDocuments(ProvidedFeatures.of(provider), DIRECTORY, provider);
    }

    /**
     * The documents of a fetcher.
     *
     * @param provider the provider of the fetcher
     * @return its documents, in {@link #DIRECTORY}
     */
    public static FeatureDocuments of(FetcherProvider provider) {
        return new FeatureDocuments(ProvidedFeatures.of(provider), DIRECTORY, provider);
    }

    /**
     * The documents of a connector.
     *
     * @param provider the provider of the connector
     * @return its documents, in {@link #DIRECTORY}
     */
    public static FeatureDocuments of(ConnectorProvider provider) {
        return new FeatureDocuments(ProvidedFeatures.of(provider), DIRECTORY, provider);
    }

    /**
     * The same documents in another folder.
     *
     * @param folder the folder
     * @return the documents there
     */
    public FeatureDocuments in(Path folder) {
        return new FeatureDocuments(feature, folder, provider);
    }

    /**
     * The file of the JSON document: {@code <name>-<version>.json} in the folder.
     *
     * @return the file
     */
    public Path json() {
        return directory.resolve(FeatureDocument.fileName(feature));
    }

    /**
     * The file of the reference: {@code <name>.md} in the folder.
     *
     * @return the file
     */
    public Path markdown() {
        return directory.resolve(feature.name() + ".md");
    }

    /**
     * The file of the grammar: {@code <name>.tmLanguage.json} in the folder.
     *
     * @return the file
     */
    public Path grammar() {
        return directory.resolve(TextMateGrammar.fileName(feature));
    }

    /**
     * Checks the three documents ({@link #assertJson()}, {@link #assertMarkdown()}, {@link #assertGrammar()}), or
     * writes them: each is checked, or written, even when one before it fails, so a new feature gets all three in one
     * run.
     */
    public void assertWritten() {
        assertAll(this::assertJson, this::assertMarkdown, this::assertGrammar);
    }

    /**
     * Checks that the JSON document has the form of the schema and is the file, or writes the file.
     */
    public void assertJson() {
        language();
        assertDocument(FeatureDocument.json(feature), json());
    }

    /**
     * Checks that the reference starts with its front matter, a {@code title} and a {@code description}, which the
     * documentation site reads, and holds every table the feature has, each as the feature gives it, and no other, or
     * writes its tables, and then has the shape {@link #assertPage(Path)} checks; a feature with no reference yet gets
     * one with its front matter and every table in its place, and the test fails once.
     */
    public void assertMarkdown() {
        Language language = language();
        Path file = markdown();
        if (!Files.exists(file)) {
            Golden.assertGolden(FeatureTables.skeleton(feature, language), file);
            return;
        }
        String document = Golden.read(file);
        if (!hasFrontMatter(document)) {
            fail(file + ": the reference starts with no front matter: a line ---, a line title:, a line description:"
                    + " and a line --- again");
        }
        try {
            Golden.assertGolden(FeatureTables.fill(document, feature, language), file);
        } catch (IllegalArgumentException e) {
            fail(file + ": " + e.getMessage());
        }
        assertPage(file);
    }

    /**
     * Checks the shape of a feature's reference: it opens with {@code ## An example}, a text in a {@code dc} block
     * that uses the feature, and then its {@code ## Grammar}; the grammar of a query language, a fetcher or a
     * connector writes each word of the reference's generated tables as their column Syntax does, and no word they do
     * not have. {@link #assertMarkdown()} checks it after the tables; dc checks its own references with it too.
     *
     * @param file the reference
     */
    public static void assertPage(Path file) {
        FeaturePage.assertShape(file.toString(), Golden.read(file));
    }

    private static boolean hasFrontMatter(String document) {
        if (!document.startsWith("---\n")) {
            return false;
        }
        int end = document.indexOf("\n---\n", 3);
        if (end < 0) {
            return false;
        }
        String matter = document.substring(0, end + 1);
        return matter.contains("\ntitle: ") && matter.contains("\ndescription: ");
    }

    /**
     * Checks that the grammar is the one the feature's tables give, or writes it.
     */
    public void assertGrammar() {
        language();
        Golden.assertGolden(TextMateGrammar.injection(feature), grammar());
    }

    /**
     * Checks that a feature's JSON document has the form of the schema and is the file, or writes the file.
     *
     * @param document the document, as dc writes it
     * @param file     the file
     */
    public static void assertDocument(String document, Path file) {
        List<String> errors = schema().errors(document);
        assertTrue(errors.isEmpty(), () -> file.getFileName() + " does not have the form of " + SCHEMA + ": "
                + errors);
        Golden.assertGolden(document, file);
    }

    /**
     * The checker of the schema of every feature's JSON document, {@code feature.schema.json} (the one in dc's
     * {@code docs/language}).
     *
     * @return the checker
     */
    public static JsonSchemaCheck schema() {
        try (InputStream in = FeatureDocuments.class.getResourceAsStream(SCHEMA)) {
            if (in == null) {
                throw new IllegalStateException(SCHEMA + " is not beside " + FeatureDocuments.class.getName());
            }
            return JsonSchemaCheck.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the feature beside dc's features, as one language: a word or a name of the built-in ones is refused, and so is
    // the name of a feature every server has besides them, unless this is that feature's own provider
    private Language language() {
        String taken = DC_FEATURES.get(feature.name());
        if (taken != null && !taken.equals(provider)) {
            return fail(feature.use() + " has the name of a built-in feature of every dc server ("
                    + feature.name() + ", by "
                    + taken + "): a server would refuse to load it");
        }
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(feature);
        try {
            return new Language(features);
        } catch (IllegalArgumentException e) {
            return fail(feature.use() + " cannot be loaded alongside dc's features: " + e.getMessage());
        }
    }
}
