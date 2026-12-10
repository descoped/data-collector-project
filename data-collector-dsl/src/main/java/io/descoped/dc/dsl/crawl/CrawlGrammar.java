package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.api.ApiGrammar;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.core.Parser.Failure;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;

/**
 * The grammar of the feature {@code crawl}: the parser of the core gives it each line whose word {@code crawl} owns
 * ({@link CrawlFeature}): a crawl, and the lines of its block that are {@code crawl}'s own. The {@code auth} line of a
 * crawl is {@code auth}'s, and goes to its grammar.
 */
// Public for BuiltIn, which composes the features, and not part of the API: its signatures take types of
// io.descoped.dc.dsl.core, which the module does not export.
@SuppressWarnings("exports")
public final class CrawlGrammar implements Grammar {

    // what a value may be, after what it says it is: "a prefix (a string, ...)"
    private static final String KINDS_OF_VALUE = " (" + Parser.A_VALUE.substring("a value (".length());

    private final Parser p;
    private final ApiGrammar api;

    /**
     * The grammar of crawl for a parser.
     *
     * @param parser the parser it reads through
     * @param api    the grammar of api, which reads the queries and the fetcher of a crawl
     */
    public CrawlGrammar(Parser parser, ApiGrammar api) {
        this.p = parser;
        this.api = api;
    }

    /** The statement a word of crawl starts, where it stands. */
    @Override
    public Statement statement(Word word) {
        if (word.in().equals(CoreFeature.SPECIFICATION)) {
            return crawl();
        }
        return switch (word.word()) {
            case CrawlFeature.WITHIN -> within();
            case CrawlFeature.SITEMAPS -> sitemaps();
            case CrawlFeature.FOLLOW -> follow();
            case CrawlFeature.KEEP -> keep();
            case CrawlFeature.PAGES -> pages();
            case CrawlFeature.REVISIT -> revisit();
            default -> robotsAllow();
        };
    }

    // crawl name url { ... }
    private Crawl crawl() {
        return p.statement((sink, first) -> {
            Name name = null;
            Value url = null;
            Token open;
            try {
                name = p.name("the name of the function after 'crawl'");
                url = p.value("the URL" + KINDS_OF_VALUE + " after the name of the function");
                open = p.openBlock(Parser.TO_OPEN + CrawlFeature.CRAWL);
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<CrawlLine> lines = new ArrayList<>();
            p.wordLines(open, first, CrawlFeature.CRAWL, Parser.named(CrawlFeature.CRAWL, name),
                    line -> lines.add((CrawlLine) line));
            Leading close = p.closeBlock(sink);
            return new Crawl(p.span(first), sink.trivia(), name, url, lines, close);
        });
    }

    // within prefix, and except prefix, ... when it leaves some out
    private Within within() {
        return p.statement((sink, first) -> {
            Value prefix = p.value("a prefix" + KINDS_OF_VALUE + " after 'within'");
            List<Value> except = new ArrayList<>();
            if (p.isWord(CrawlFeature.EXCEPT)) {
                p.advance();
                except.add(p.value("a prefix" + KINDS_OF_VALUE + " after 'except'"));
                while (p.is(Kind.COMMA)) {
                    p.advance();
                    except.add(p.value("a prefix" + KINDS_OF_VALUE + " after ','"));
                }
            }
            return new Within(p.span(first), sink.trivia(), prefix, except);
        });
    }

    // sitemaps from robots, url, ...
    private Sitemaps sitemaps() {
        return p.statement((sink, first) -> {
            p.expectWord("from", "after 'sitemaps'");
            List<SitemapSource> sources = new ArrayList<>();
            sources.add(sitemapSource("'from'"));
            while (p.is(Kind.COMMA)) {
                p.advance();
                sources.add(sitemapSource("','"));
            }
            return new Sitemaps(p.span(first), sink.trivia(), sources);
        });
    }

    // robots, or the URL of a sitemap; robots and a '.' is a call of a function of the provider robots
    private SitemapSource sitemapSource(String after) {
        if (p.isWord(CrawlFeature.ROBOTS) && !p.peekSecond().is(Kind.DOT)) {
            return new RobotsSitemaps(p.advance().span());
        }
        Value url = p.value("robots, or the URL of a sitemap" + KINDS_OF_VALUE + ", after " + after);
        return new SitemapUrl(url.span(), url);
    }

    // follow links to depth n, and follow links in query to depth n with a region
    private FollowLinks follow() {
        return p.statement((sink, first) -> {
            p.expectWord("links", "after 'follow'");
            Query region = null;
            if (p.isWord("in")) {
                p.advance();
                region = api.query("'in'");
            }
            p.expectWord("to", region == null ? "after 'links'" : "after the query of 'in'");
            p.expectWord("depth", "after 'to'");
            IntegerLiteral depth = p.number("the most depth (a whole number) after 'depth'");
            return new FollowLinks(p.span(first), sink.trivia(), region, depth);
        });
    }

    // keep kind, ...
    private Keep keep() {
        return p.statement((sink, first) -> {
            List<Name> kinds = new ArrayList<>();
            kinds.add(p.name("a kind of document after 'keep'"));
            while (p.is(Kind.COMMA)) {
                p.advance();
                kinds.add(p.name("a kind of document after ','"));
            }
            return new Keep(p.span(first), sink.trivia(), kinds);
        });
    }

    // pages at most n
    private Pages pages() {
        return p.statement((sink, first) -> {
            p.expectWord("at", "after 'pages'");
            p.expectWord("most", "after 'at'");
            IntegerLiteral most = p.number("the most entries (a whole number) after 'most'");
            return new Pages(p.span(first), sink.trivia(), most);
        });
    }

    // revisit after n days
    private Revisit revisit() {
        return p.statement((sink, first) -> {
            p.expectWord("after", "after 'revisit'");
            IntegerLiteral days = p.number("the days (a whole number) after 'after'");
            p.expectWord("days", "after the number of days");
            return new Revisit(p.span(first), sink.trivia(), days);
        });
    }

    // robots allow prefix
    private RobotsAllow robotsAllow() {
        return p.statement((sink, first) -> {
            p.expectWord("allow", "after 'robots'");
            Value prefix = p.value("a prefix" + KINDS_OF_VALUE + " after 'allow'");
            return new RobotsAllow(p.span(first), sink.trivia(), prefix);
        });
    }
}
