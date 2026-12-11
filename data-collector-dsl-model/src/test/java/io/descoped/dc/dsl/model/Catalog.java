package io.descoped.dc.dsl.model;

import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.language.WordBuilder;

import java.util.ArrayList;
import java.util.List;

import static io.descoped.dc.dsl.language.Part.choice;
import static io.descoped.dc.dsl.language.Part.keyword;
import static io.descoped.dc.dsl.language.Part.named;
import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.option;
import static io.descoped.dc.dsl.language.Part.repeat;
import static io.descoped.dc.dsl.language.Part.sign;

/**
 * A made-up connector, {@code catalog 1}, in the tables of data-collector-dsl, as dc maps a provider's grammar to
 * them: a word of every kind of slot, an option, choices, repeats, a block of its own, the login line it takes
 * from {@code auth}, and a slot that names another login; and the language of the built-in features with it.
 */
final class Catalog {

    static final String NAME = "catalog";
    static final String SHELF = "catalog-shelf";

    static final Feature FEATURE = feature();

    static final Language LANGUAGE = with(FEATURE);

    private Catalog() {
    }

    static Language with(Feature... connectors) {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.addAll(List.of(connectors));
        return new Language(features);
    }

    private static Feature feature() {
        List<Block> blocks = List.of(
                new Block(NAME, "the catalog", "What a catalog's function reads.", List.of("the login",
                        "the shelves", "the content"), "shelves", List.of()),
                new Block(SHELF, "the shelf", "What is read of a shelf.", List.of("the lines"), null, List.of()));
        List<Word> words = List.of(
                WordBuilder.word("shelves", NAME, "shelves", 1)
                        .follows(choice(List.of(keyword("all")), List.of(repeat(named("shelf", "string",
                                "shelf")))), opens(SHELF))
                        .means("The shelves read, and what of them.").build(),
                WordBuilder.word("books", SHELF, "line", 0).once()
                        .follows(choice(List.of(keyword("all")), List.of(repeat(named("book", "data-name",
                                "book")))))
                        .byDefault("all").means("The books of a shelf that are read.").build(),
                WordBuilder.word("pages", SHELF, "line", 0).once()
                        .follows(option(keyword("with"), keyword("auth"), named("login", "login", "login")))
                        .means("The pages of the books are read too, with another login when it names one.")
                        .build(),
                WordBuilder.word("files", NAME, "content", 2).once()
                        .follows(choice(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                                named("most", "number", "most megabytes"), keyword("MB"))))
                        .byDefault("up to 250 MB").means("Which files' content is stored.").build(),
                WordBuilder.word("every", NAME, "content", 2).once()
                        .follows(named("period", "duration", "period"), option(keyword("from"),
                                named("start", "name", "start")))
                        .means("How often the catalog is read again.").build(),
                WordBuilder.word("tag", NAME, "content", 2)
                        .follows(sign("("), named("tag", "value", "tag"), sign(")"))
                        .means("A tag the catalog's requests send.").build());
        return Feature.connector(NAME, Version.of(1), "The catalog", "Reads a made-up catalog of books.",
                List.of("api", "auth"), blocks, words, List.of(AuthFeature.loginOf(NAME, 0)),
                List.of(new DiagnosticCode("catalog.out-of-range", "A number out of its range.")));
    }
}
