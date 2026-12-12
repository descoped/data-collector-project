package io.descoped.dc.connector.sharepoint;

import io.descoped.dc.api.grammar.Block;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Part;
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
 *   lists all                              (or: lists none, lists Announcements, "Team Tasks")
 *   site-pages all                         (or: site-pages none)
 *   files up to 200 MB                     (or: files none)
 *   versions latest                        (or: versions all)
 *   permissions none                       (or: permissions libraries, permissions files)
 *   links drop-anonymous-urls              (or: links keep-urls)
 *   site-permissions none                  (or: site-permissions sites|lists|items with auth sharepoint-rest)
 * }
 * </pre>
 */
final class SharePointWords {

    static final String NAME = "sharepoint";

    // the most megabytes of the line files: 8 GiB, the default most of a body dc writes to a file
    static final long MOST_MB = 8192;
    private static final String SITES = "sites";
    private static final String LISTS = "lists";
    private static final String PERMISSIONS = "permissions";

    private SharePointWords() {
    }

    // the login that asks SharePoint's REST API, which a slot of the kind login names
    private static Part withLogin() {
        return option(keyword("with"), keyword("auth"), slot("login", SlotKind.LOGIN, "login"));
    }

    static FeatureGrammar grammar() {
        List<Block> blocks = List.of(new Block(NAME, "the SharePoint function", "What is read of SharePoint Online.",
                List.of("the login", "the sites", "the content"), SITES));
        List<Word> words = List.of(
                Word.of(SITES, NAME, SITES, 1, "The sites read: every site the app can read, with or without"
                                + " personal sites (OneDrive), or the sites listed by their URLs; each with its"
                                + " subsites.",
                        choice(List.of(List.of(keyword("all"), option(keyword("except"), keyword("personal"))),
                                List.of(repeat(slot("site", SlotKind.STRING, "site URL")))))).once()
                        .withRequired().withCodes(Codes.NOT_A_SITE, Codes.SITE_TWICE),
                Word.of("drives", NAME, "drives", 1, "The document libraries of each site that are read, by name.",
                        choice(List.of(List.of(keyword("all")), List.of(keyword("none")),
                                List.of(repeat(slot("drive", SlotKind.DATA_NAME, "drive")))))).once()
                        .withDefault("all"),
                Word.of(LISTS, NAME, LISTS, 1, "The lists of each site that are read, by name, each with its"
                                + " items: neither a document library, which is a drive, nor the library of the"
                                + " site's pages.",
                        choice(List.of(List.of(keyword("all")), List.of(keyword("none")),
                                List.of(repeat(slot("list", SlotKind.DATA_NAME, "list")))))).once()
                        .withDefault("all"),
                Word.of("site-pages", NAME, "site-pages", 1, "Whether each site's pages are read, each with its"
                                + " canvas layout: its sections, columns and web parts.",
                        choice(List.of(List.of(keyword("all")), List.of(keyword("none"))))).once()
                        .withDefault("all"),
                Word.of("files", NAME, "content", 2, "Which files' content is stored: a file above the most gets a"
                                + " record content-skipped; a file larger than one message of the store is stored"
                                + " in parts.",
                        choice(List.of(List.of(keyword("none")), List.of(keyword("up"), keyword("to"),
                                slot("most", SlotKind.NUMBER, "most megabytes"), keyword("MB"))))).once()
                        .withDefault("every file").withCodes(Codes.OUT_OF_RANGE),
                Word.of("versions", NAME, "versions", 2, "Whether each file's previous versions are stored beside"
                                + " its content: the list of its versions, and the bytes of each previous version"
                                + " new to the pass.",
                        choice(List.of(List.of(keyword("latest")), List.of(keyword("all"))))).once()
                        .withDefault("latest"),
                Word.of(PERMISSIONS, NAME, PERMISSIONS, 2, "Whether who has access is stored: the permissions of"
                                + " each document library, or of each library and each folder and file in it, as"
                                + " Graph lists them, less the URL of a sharing link that needs no sign-in, which is"
                                + " a credential (see links).",
                        choice(List.of(List.of(keyword("none")), List.of(keyword("libraries")),
                                List.of(keyword("files"))))).once().withDefault("none"),
                Word.of("links", NAME, "links", 2, "Whether the URL of a sharing link that needs no sign-in (scope"
                                + " anonymous, or none) is stored with the permissions: it is a credential, so it is"
                                + " left out unless the text keeps it; the URL of a link that needs a sign-in is"
                                + " kept. The same holds for the share id in the name of the hidden group of a link, in"
                                + " the role assignments of site-permissions.",
                        choice(List.of(List.of(keyword("drop-anonymous-urls")), List.of(keyword("keep-urls")))))
                        .once().withDefault("drop-anonymous-urls").withCodes(Codes.LINKS_UNUSED),
                Word.of("site-permissions", NAME, PERMISSIONS, 2, "Whether who has access to the sites, lists and"
                                + " list items is stored: their role assignments, as SharePoint's own REST API gives"
                                + " them, which Microsoft Graph does not. It takes another login than the block's,"
                                + " whose token is for the tenant's SharePoint host and which lists that host with"
                                + " for: sites reads each site's, lists adds each list's, items adds each list item"
                                + " that has role assignments of its own.",
                        choice(List.of(List.of(keyword("none")), List.of(keyword(SITES)),
                                List.of(keyword(LISTS)), List.of(keyword("items")))), withLogin())
                        .once().withDefault("none")
                        .withCodes(Codes.SITE_PERMISSIONS_LOGIN));
        List<Code> codes = List.of(
                new Code(Codes.SITE_PERMISSIONS_LOGIN, "The line site-permissions reads role assignments (sites,"
                        + " lists or items) and names no login after with auth, which SharePoint's REST API needs"
                        + " (it takes only a token for the tenant's SharePoint host), or it reads none and names one."),
                new Code(Codes.NOT_A_SITE, "A listed site is not an https URL with a host and no query or fragment."),
                new Code(Codes.SITE_TWICE, "A site listed twice."),
                new Code(Codes.LINKS_UNUSED, "The line links is given and the text reads no permissions or role assignments."),
                new Code(Codes.OUT_OF_RANGE, "A number of megabytes of the line files that is 0 or above "
                        + MOST_MB + "."),
                new Code(Codes.RESYNC, "Graph refused a drive's delta link and the changes since a time, or a"
                        + " list's delta link: the drive or the list is listed again from its start."),
                new Code(Codes.SITES_ALL_REFUSED, "Graph refused the listing of every site (403): the app may read"
                        + " only the sites it was granted, which the text lists."),
                new Code(Codes.SITE_NOT_FOUND, "Graph answered a listed site with 404."),
                new Code(Codes.REREAD, "A drive's delta link was made for fewer permissions than the text asks for now:"
                        + " the drive is listed again from its start."),
                new Code(Codes.NO_LINK, "A page of a drive's or a list's delta has neither a next link nor a delta"
                        + " link."),
                new Code(Codes.REFUSED, "Graph answered what the walk cannot go on from."),
                new Code(Codes.NOT_JSON, "Graph answered with what is not JSON."));
        return new FeatureGrammar(blocks, words, List.of(new Taken(TakenWord.AUTH, NAME, 0)), codes);
    }
}
