package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.ParseResult;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Uses;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads the text of a specification into the model ({@code io.descoped.dc.api.model}).
 * <p>
 * The text is parsed first ({@link SpecificationParser}). When the parser reports a mistake, the reading stops there:
 * each mistake is a {@link Diagnostic} with the parser's code, message and place, and there is no model, since a tree
 * read after a mistake can lack parts. Otherwise the tree is turned into the model, one reading for each production,
 * and what the syntax allows but the model cannot hold (a name written twice, a second line of a kind a block has one
 * of, a number out of its range; {@link ModelCodes}) is reported in the same way, each at the part of the text it is
 * about. A model is given only for a text without a diagnostic, with its {@link SourceMap}.
 * <p>
 * The start function of the model is the first function of the text. The reader checks only what the model holds,
 * one function at a time; whether the functions fit together (a call of a function the specification has, a
 * <code>store</code> inside <code>items</code>) is for the compile of the model.
 * <p>
 * It never throws for anything in the text. A message never shows the text of a string or a raw literal, since a
 * specification may hold a secret there: such a part is named by its kind. A name, a word or a number is shown, at most
 * 40 characters of it.
 */
public final class SpecificationReader {

    private SpecificationReader() {
    }

    /**
     * Reads a text in the language of the built-in features ({@link BuiltIn#LANGUAGE}).
     *
     * @param file the name of the file the text comes from, which each diagnostic and place names
     * @param text the text
     * @return the model with its source map, or the diagnostics
     * @throws NullPointerException if the file or the text is {@code null}
     */
    public static ReadResult read(String file, String text) {
        return read(file, text, BuiltIn.LANGUAGE);
    }

    /**
     * Reads a text in a language: the built-in features and those an application has besides them. The Data
     * Collector reads with the language of every feature it has ({@code SpecificationCheck.language()} of
     * data-collector-core).
     *
     * @param file     the name of the file the text comes from, which each diagnostic and place names
     * @param text     the text
     * @param language the language ({@link SpecificationParser#parse(String, String, Language)})
     * @return the model with its source map, or the diagnostics
     * @throws NullPointerException     if the file, the text or the language is {@code null}
     * @throws IllegalArgumentException if the parser cannot read the language, or it has a connector, which the
     *                                  model cannot hold yet
     */
    public static ReadResult read(String file, String text, Language language) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(text, "text");
        for (Feature feature : language.features()) {
            if (feature.kind() == Feature.Kind.CONNECTOR) {
                throw new IllegalArgumentException("the model has no connector, and the language has "
                        + feature.use());
            }
        }
        ParseResult parsed = SpecificationParser.parse(file, text, language);
        if (parsed.hasErrors()) {
            return new ReadResult(null, parsed.diagnostics().stream().map(Reading::diagnostic).toList(), null);
        }
        Reading reading = new Reading(file);
        Specification specification = specification(reading, parsed.tree().specification());
        List<Diagnostic> diagnostics = reading.diagnostics();
        if (!diagnostics.isEmpty()) {
            return new ReadResult(null, diagnostics, null);
        }
        return new ReadResult(specification, List.of(), new SourceMap(reading.file(), reading.places(), reading.functions()));
    }

    private static Specification specification(Reading reading, io.descoped.dc.dsl.syntax.Specification syntax) {
        reading.put(SourceMap.Key.of(SourceMap.Key.SPECIFICATION), syntax.span());
        String name = ValueReader.name(reading, syntax.name(), "the name of the specification");
        HeaderReader headers = new HeaderReader(reading);
        headers.read(syntax.headers());
        // the parser refuses a specification without its topic or its uses line
        Template topic = headers.topic();
        Map<String, FeatureVersion> uses = uses(reading, syntax.uses());
        FunctionReader functions = new FunctionReader(reading);
        Map<String, Function> byId = new LinkedHashMap<>();
        Map<String, Span> seen = new HashMap<>();
        for (io.descoped.dc.dsl.syntax.Function function : syntax.functions()) {
            Function read = functions.function(function);
            if (reading.unique(seen, name(function), ModelCodes.DUPLICATE_FUNCTION, "the function")) {
                byId.put(read.id(), read);
            }
        }
        // the parser gives no tree without a function, so there is a first one
        String start = name(syntax.functions().getFirst()).text();
        return new Specification(syntax.id().text(), name, uses, topic, headers.parameters(), headers.source(),
                headers.logins(), byId, start);
    }

    // the features of the uses line, by name, each at its place; the parser refuses one named twice
    private static Map<String, FeatureVersion> uses(Reading reading, Uses uses) {
        Map<String, FeatureVersion> features = new LinkedHashMap<>();
        reading.put(SourceMap.Key.of(SourceMap.Key.USES), uses.span());
        for (FeatureUse use : uses.features()) {
            String feature = use.feature().text();
            features.put(feature, new FeatureVersion(use.version().major(), use.version().minor()));
            reading.put(new SourceMap.Key(SourceMap.Key.USE, feature, null, 0), use.span());
        }
        return features;
    }

    private static io.descoped.dc.dsl.syntax.Name name(io.descoped.dc.dsl.syntax.Function function) {
        return switch (function) {
            case io.descoped.dc.dsl.api.Request request -> request.name();
            case io.descoped.dc.dsl.api.Feed feed -> feed.name();
            case io.descoped.dc.dsl.crawl.Crawl crawl -> crawl.name();
            case io.descoped.dc.dsl.journey.Journey journey -> journey.name();
            case io.descoped.dc.dsl.connector.ConnectorFunction connector -> connector.name();
        };
    }
}
