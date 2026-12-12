package io.descoped.dc.dsl.model.crawl;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.FollowLinks;
import io.descoped.dc.api.model.crawl.RobotsSitemaps;
import io.descoped.dc.api.model.crawl.SitemapSource;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.crawl.CrawlFeature;
import io.descoped.dc.dsl.crawl.Keep;
import io.descoped.dc.dsl.crawl.Pages;
import io.descoped.dc.dsl.crawl.Revisit;
import io.descoped.dc.dsl.crawl.RobotsAllow;
import io.descoped.dc.dsl.crawl.Sitemaps;
import io.descoped.dc.dsl.model.api.QueryWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;

import java.util.ArrayList;
import java.util.List;

/**
 * A crawl, the mirror of {@link CrawlReader}: its URL, then its lines in the order of its block's sections, the
 * <code>auth</code> line, the <code>fetch with</code> line when it fetches its HTML pages through another fetcher than
 * {@code http}, each <code>within</code>, the <code>sitemaps</code> when it has some, the
 * <code>follow</code> when it follows links, the <code>keep</code> when it keeps
 * some kinds, the <code>pages at most</code> when it has a most, the <code>revisit after</code> when it has days,
 * and each <code>robots allow</code>. A crawl uses the
 * feature {@code crawl}, {@code auth} when it names a login, and its fetcher's when it names one.
 */
public final class CrawlWriter {

    private CrawlWriter() {
    }

    public static io.descoped.dc.dsl.crawl.Crawl crawl(Printing printing, Crawl crawl) {
        StepAddress at = StepAddress.of(crawl.id());
        String named = Printing.named(CrawlFeature.CRAWL, crawl.id());
        printing.uses(CrawlFeature.NAME, () -> at, null);
        Name name = printing.name(crawl.id(), at, "id", "the function");
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, crawl.url(), at, "url", "the URL of "
                + named);
        List<CrawlLine> lines = new ArrayList<>();
        if (crawl.login() != null) {
            printing.uses(AuthFeature.NAME, () -> at, "login");
            lines.add(new RequestAuth(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(crawl.login(), at, "login",
                    "the login")));
        }
        if (crawl.fetch() != null) {
            lines.add(ValueWriter.fetch(printing, crawl.fetch(), at, named));
        }
        for (int i = 0; i < crawl.within().size(); i++) {
            lines.add(within(printing, crawl.within().get(i), at.part("within").index(i), named));
        }
        if (!crawl.sitemaps().isEmpty()) {
            lines.add(sitemaps(printing, crawl.sitemaps(), at.part("sitemaps"), named));
        }
        if (crawl.follow() != null) {
            lines.add(follow(printing, crawl.follow(), at.part("follow")));
        }
        if (!crawl.keep().isEmpty()) {
            lines.add(new Keep(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.names(crawl.keep(), at.part("keep"),
                    null, "the kind")));
        }
        if (crawl.pages() != null) {
            lines.add(new Pages(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(crawl.pages())));
        }
        if (crawl.revisit() != null) {
            lines.add(new Revisit(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(crawl.revisit())));
        }
        for (int i = 0; i < crawl.robotsAllow().size(); i++) {
            lines.add(new RobotsAllow(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing,
                    crawl.robotsAllow().get(i), at.part("robotsAllow").index(i), null, "a robots allow of "
                            + named)));
        }
        return new io.descoped.dc.dsl.crawl.Crawl(Printing.NO_SPAN, printing.trivia(at), name, url, lines,
                Leading.NONE);
    }

    private static io.descoped.dc.dsl.crawl.Within within(Printing printing, Within within, StepAddress at,
                                                           String named) {
        io.descoped.dc.dsl.syntax.Value prefix = ValueWriter.value(printing, within.prefix(), at, "prefix",
                "a prefix of " + named);
        List<io.descoped.dc.dsl.syntax.Value> except = new ArrayList<>(within.except().size());
        for (int j = 0; j < within.except().size(); j++) {
            except.add(ValueWriter.value(printing, within.except().get(j), at.part("except").index(j), null,
                    "an except of " + named));
        }
        return new io.descoped.dc.dsl.crawl.Within(Printing.NO_SPAN, Printing.NO_TRIVIA, prefix, except);
    }

    private static io.descoped.dc.dsl.crawl.FollowLinks follow(Printing printing, FollowLinks follow,
                                                                StepAddress at) {
        io.descoped.dc.dsl.api.Query region = follow.region() == null ? null
                : QueryWriter.query(printing, follow.region(), at.part("region"));
        return new io.descoped.dc.dsl.crawl.FollowLinks(Printing.NO_SPAN, Printing.NO_TRIVIA, region,
                Printing.integer(follow.depth()));
    }

    private static Sitemaps sitemaps(Printing printing, List<SitemapSource> sources, StepAddress at, String named) {
        List<io.descoped.dc.dsl.crawl.SitemapSource> written = new ArrayList<>(sources.size());
        for (int i = 0; i < sources.size(); i++) {
            StepAddress sourceAt = at.index(i);
            written.add(switch (sources.get(i)) {
                case RobotsSitemaps _ -> new io.descoped.dc.dsl.crawl.RobotsSitemaps(Printing.NO_SPAN);
                case SitemapUrl(Value url) -> new io.descoped.dc.dsl.crawl.SitemapUrl(Printing.NO_SPAN,
                        ValueWriter.value(printing, url, sourceAt, null, "a sitemap of " + named));
            });
        }
        return new Sitemaps(Printing.NO_SPAN, Printing.NO_TRIVIA, written);
    }
}
