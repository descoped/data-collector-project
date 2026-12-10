package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.api.ApiPrinting;
import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Line;
import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

import static io.descoped.dc.dsl.core.Line.COMMA;
import static io.descoped.dc.dsl.core.Line.OPEN;
import static io.descoped.dc.dsl.core.Printer.required;

/**
 * The printing of the statements of {@code crawl}: the crawl and its own lines. The lines it takes from other
 * features, a fetcher and a login, are printed by their owners.
 */
// Public for BuiltIn, which composes the features, and not part of the API: its signatures take types of
// io.descoped.dc.dsl.core, which the module does not export.
@SuppressWarnings("exports")
public final class CrawlPrinting implements FeaturePrinting {

    /** Prints the statements of {@code crawl}. */
    public CrawlPrinting() {
    }

    @Override
    public boolean print(Statement statement, Printer printer) {
        switch (statement) {
            case Crawl crawl -> {
                Value url = required(crawl.url(), "the URL of a crawl");
                printer.open(crawl.trivia(), new Line().word("crawl").name(crawl.name()).value(url).word(OPEN));
                printer.block(crawl.trivia(), crawl.lines(), crawl.close());
            }
            case CrawlLine line -> {
                if (!crawlLine(line, printer)) {
                    return false;
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // the lines of a crawl that are its own; false for the others
    private static boolean crawlLine(CrawlLine line, Printer printer) {
        switch (line) {
            case Within within -> {
                Line text = new Line().word("within").value(within.prefix());
                values(text, "except", within.except());
                printer.line(within.trivia(), text);
            }
            case Sitemaps sitemaps -> {
                Line text = new Line().word("sitemaps").word("from");
                for (int i = 0; i < sitemaps.sources().size(); i++) {
                    if (i > 0) {
                        text.tight(COMMA);
                    }
                    switch (sitemaps.sources().get(i)) {
                        case RobotsSitemaps _ -> text.word("robots");
                        case SitemapUrl sitemap -> text.value(sitemap.url());
                    }
                }
                printer.line(sitemaps.trivia(), text);
            }
            case FollowLinks follow -> {
                Line text = new Line().word("follow").word("links");
                if (follow.region() != null) {
                    ApiPrinting.query(text.word("in"), follow.region());
                }
                printer.line(follow.trivia(), text.word("to").word("depth").word(follow.depth().written()));
            }
            case Keep keep -> printer.line(keep.trivia(), new Line().names("keep", keep.kinds()));
            case Pages pages -> printer.line(pages.trivia(), new Line().word("pages").word("at").word("most")
                    .word(pages.most().written()));
            case Revisit revisit -> printer.line(revisit.trivia(), new Line().word("revisit").word("after")
                    .word(revisit.days().written()).word("days"));
            case RobotsAllow allow -> printer.line(allow.trivia(), new Line().word("robots").word("allow")
                    .value(allow.prefix()));
            default -> {
                return false;
            }
        }
        return true;
    }

    // a keyword and the values after it, separated by commas; nothing when there are none
    private static void values(Line line, String keyword, List<Value> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i == 0) {
                line.word(keyword);
            } else {
                line.tight(COMMA);
            }
            line.value(values.get(i));
        }
    }
}
