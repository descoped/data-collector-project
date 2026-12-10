package io.descoped.dc.connector.sharepoint;

import io.descoped.dc.api.grammar.Block;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.SlotKind;
import io.descoped.dc.api.grammar.Taken;
import io.descoped.dc.api.grammar.TakenWord;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.connector.sharepoint.graph.Codes;

import java.util.List;

import static io.descoped.dc.api.grammar.Part.choice;
import static io.descoped.dc.api.grammar.Part.keyword;
import static io.descoped.dc.api.grammar.Part.option;
import static io.descoped.dc.api.grammar.Part.repeat;
import static io.descoped.dc.api.grammar.Part.slot;

/**
 * The words of {@code sharepoint 1}, as data:
 *
 * <pre>
 * sharepoint contoso {
 *   auth entra
 *   sites all except personal              (or: sites "https://contoso.sharepoint.com/sites/hr", ...)
 *   drives all                             (or: drives none, drives Documents, "Shared Documents")
 *   files up to 200 MB                     (or: files none)
 * }
 * </pre>
 */
final class SharePointWords {

    static final String NAME = "sharepoint";

    // the most megabytes of the line files: 8 GiB, the default most of a body dc writes to a file
    static final long MOST_MB = 8192;

    private SharePointWords() {
    }

    static FeatureGrammar grammar() {
        List<Block> blocks = List.of(new Block(NAME, "the SharePoint function", "What is read of SharePoint Online.",
                List.of("the login", "the sites", "the content"), "sites"));
        List<Word> words = List.of(
                Word.of("sites", NAME, "sites", 1, "The sites read: every site the app can read, with or without"
                                + " personal sites (OneDrive), or the sites listed by their URLs; each with its"
                                + " subsites.",
                        choice(List.of(List.of(keyword("all"), option(keyword("except"), keyword("personal"))),
                                List.of(repeat(slot("site", SlotKind.STRING, "site URL")))))).once()
                        .withRequired().withCodes(Codes.NOT_A_SITE, Codes.SITE_TWICE),
                Word.of("drives", NAME, "drives", 1, "The document libraries of each site that are read, by name.",
                        choice(List.of(List.of(keyword("all")), List.of(keyword("none")),
                                List.of(repeat(slot("drive", SlotKind.DATA_NAME, "drive")))))).once()
                        .withDefault("all"),
                Word.of("files", NAME, "content", 2, "Which files' content is stored: a file above the most gets a"
                                + " record content-skipped; a file larger than one message of the store is stored"
                                + " in parts.",
                        choice(List.of(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                                slot("most", SlotKind.NUMBER, "most megabytes"), keyword("MB"))))).once()
                        .withDefault("every file").withCodes(Codes.OUT_OF_RANGE));
        List<Code> codes = List.of(
                new Code(Codes.NOT_A_SITE, "A listed site is not an https URL with a host and no query or fragment."),
                new Code(Codes.SITE_TWICE, "A site listed twice."),
                new Code(Codes.OUT_OF_RANGE, "A number of megabytes of the line files that is 0 or above "
                        + MOST_MB + "."),
                new Code(Codes.RESYNC, "Graph refused a drive's delta link and the changes since a time: the"
                        + " drive is listed again from its start."),
                new Code(Codes.SITES_ALL_REFUSED, "Graph refused the listing of every site (403): the app may read"
                        + " only the sites it was granted, which the text lists."),
                new Code(Codes.SITE_NOT_FOUND, "Graph answered a listed site with 404."),
                new Code(Codes.NO_LINK, "A page of a drive's delta has neither a next link nor a delta link."),
                new Code(Codes.REFUSED, "Graph answered what the walk cannot go on from."),
                new Code(Codes.NOT_JSON, "Graph answered with what is not JSON."));
        return new FeatureGrammar(blocks, words, List.of(new Taken(TakenWord.AUTH, NAME, 0)), codes);
    }
}
