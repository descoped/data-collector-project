package io.descoped.dc.test.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.grammar.Block;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.grammar.SlotKind;
import io.descoped.dc.api.grammar.Taken;
import io.descoped.dc.api.grammar.TakenWord;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.connector.Connector;

import java.util.ArrayList;
import java.util.List;

import static io.descoped.dc.api.grammar.Part.choice;
import static io.descoped.dc.api.grammar.Part.hidden;
import static io.descoped.dc.api.grammar.Part.keyword;
import static io.descoped.dc.api.grammar.Part.opens;
import static io.descoped.dc.api.grammar.Part.option;
import static io.descoped.dc.api.grammar.Part.repeat;
import static io.descoped.dc.api.grammar.Part.sign;
import static io.descoped.dc.api.grammar.Part.slot;

/**
 * A test connector, {@code catalog 1}, on the plug-in API alone, as a plug-in writes one: the words of a made-up
 * catalog of books, a word of every kind of slot, an option, choices, repeats, a block of its own, a hidden slot, the
 * login line it takes from {@code auth}, a second login for the pages of the books, and a check of its own with one
 * code. It walks the made-up catalog of
 * {@link CatalogSource} ({@link CatalogWalk}): shelves as parts, books page by page, content and pages fetched at once,
 * a shelf started over on a {@code 410} ({@link #RESET}). A deployment registers it, as dc's tests do in their test
 * resources.
 *
 * <pre>
 * catalog books {
 *   auth library
 *   shelves "fiction", "history" {
 *     books Dune, war-and-peace
 *     pages with auth reader at "https://pages.example.test"
 *   }
 *   files up to 100 MB
 *   every 1h from start
 *   tag(setting 'catalog.tag')
 * }
 * </pre>
 */
public final class CatalogConnector implements ConnectorProvider {

    /**
     * The name of the connector.
     */
    public static final String NAME = "catalog";

    /**
     * The code of its own check: a number of megabytes above {@link #MOST_MB}.
     */
    public static final String OUT_OF_RANGE = "catalog.out-of-range";

    /**
     * The code a walk restarts a shelf with: the catalog refused a link of the shelf, and the shelf is listed again
     * from its start.
     */
    public static final String RESET = "catalog.reset";

    /**
     * The most megabytes the line {@code files} takes.
     */
    public static final long MOST_MB = 1000;

    private static final String SHELF = NAME + "-shelf";

    /**
     * Creates the provider; it does nothing else.
     */
    public CatalogConnector() {
        // a provider is made to read its name: nothing to do
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public FeatureVersion version() {
        return new FeatureVersion(1, 0);
    }

    @Override
    public String title() {
        return "The catalog";
    }

    @Override
    public String meaning() {
        return "Reads a made-up catalog of books, for tests.";
    }

    @Override
    public FeatureGrammar grammar() {
        List<Block> blocks = List.of(
                new Block(NAME, "the catalog", "What a catalog's function reads.",
                        List.of("the login", "the shelves", "the content"), "shelves"),
                new Block(SHELF, "the shelf", "What is read of a shelf.", List.of("the lines"), null));
        List<Word> words = List.of(
                Word.of("shelves", NAME, "shelves", 1, "The shelves read, and what of them.",
                        choice(List.of(List.of(keyword("all")),
                                List.of(repeat(slot("shelf", SlotKind.STRING, "shelf"))))), opens(SHELF)),
                Word.of("books", SHELF, "line", 0, "The books of a shelf that are read.",
                        choice(List.of(List.of(keyword("all")),
                                List.of(repeat(slot("book", SlotKind.DATA_NAME, "book")))))).once()
                        .withDefault("all"),
                Word.of("pages", SHELF, "line", 0, "The pages of the books are read too: at the source, or with"
                        + " another login than the block's at an origin that login lists.", option(keyword("with"),
                        keyword("auth"), slot("login", SlotKind.LOGIN, "login"), keyword("at"),
                        slot("origin", SlotKind.STRING, "origin"))).once(),
                Word.of("files", NAME, "content", 2, "Which files' content is stored.",
                        choice(List.of(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                                slot("most", SlotKind.NUMBER, "most megabytes"), keyword("MB"))))).once()
                        .withDefault("up to 250 MB").withCodes(OUT_OF_RANGE),
                Word.of("every", NAME, "content", 2, "How often the catalog is read again.",
                        slot("period", SlotKind.DURATION, "period"),
                        option(keyword("from"), slot("start", SlotKind.NAME, "start"))).once(),
                Word.of("tag", NAME, "content", 2, "A tag the catalog's requests send, which may come from the"
                        + " operator's configuration.", sign("("), hidden("tag", SlotKind.VALUE, "tag"), sign(")")));
        return new FeatureGrammar(blocks, words, List.of(new Taken(TakenWord.AUTH, NAME, 0)),
                List.of(new Code(OUT_OF_RANGE, "A number of megabytes above " + MOST_MB + "."),
                        new Code(RESET, "The catalog refused a link of a shelf: the shelf is listed again from its"
                                + " start.")));
    }

    @Override
    public List<Problem> check(Connector connector) {
        List<Problem> problems = new ArrayList<>();
        for (Line files : connector.lines()) {
            Long most = files.word().equals("files") ? files.number("most") : null;
            if (most != null && most > MOST_MB) {
                problems.add(new Problem(files, "most", OUT_OF_RANGE, "The most megabytes of the line files is above "
                        + MOST_MB));
            }
        }
        return problems;
    }

    @Override
    public Walk walk(Connector connector) {
        return new CatalogWalk(connector);
    }
}
