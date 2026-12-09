package io.descoped.dc.core;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.core.CrawlShape.PageLink;
import io.descoped.dc.core.CrawlShape.Robots;
import io.descoped.dc.core.CrawlShape.SitePage;
import io.descoped.dc.core.CrawlShape.Sitemap;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * The reference of a made-up crawl: what its stream and its page topic must hold, computed on one thread from the site
 * and the text by the rules of {@code crawl 1} (design C6/C7, sections 3 to 9), without the engine. It reads the
 * {@code robots.txt} of each origin of the scope, seeds F with the crawl's URL and its sitemaps' entries, and takes F in
 * batches of {@value #BATCH}: each entry's answer read through its redirects, its record, its links with their fates in
 * F's order, and at the end of each batch its commit, which appends the links that wait and sees the final URLs of its
 * redirected entries.
 * <p>
 * Every batch is cut only once the batch before it has committed, so F grows only at commits and the reference needs
 * no timing; the engine cuts a batch as soon as F holds a whole one, and must give the same F, stream and page topic
 * whatever its places and timing.
 * <p>
 * A run that a fault ends ({@link Stop}) gives what it wrote before the entry the fault hit. A resume
 * ({@link #resume}) is the same crawl from the start, where the entries the first run wrote keep the records it wrote,
 * while the links of an entry whose batch did not commit are those of its fetch in the resume, as the engine fetches
 * such an entry again (and does not write it) to decide its links. The entries in a row that failed count on in F's
 * order across the resume: from the committed batches as they were written, then by the resume's fetches.
 */
final class CrawlOracle {

    /**
     * The entries of a batch.
     */
    static final int BATCH = 16;

    private static final int MOST_NEW = 1024;
    private static final int MOST_REDIRECTS = 10;
    private static final int ATTEMPTS = 3;
    private static final int DEEPEST_INDEX = 2;
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final HexFormat HEX = HexFormat.of();

    private CrawlOracle() {
    }

    /**
     * What ended a run before F's end.
     */
    enum Stop {
        /**
         * Nothing: F was exhausted.
         */
        NONE,
        /**
         * The task's entry limit: no entry starts at it.
         */
        LIMIT,
        /**
         * The {@value CrawlShape#FAILURES_IN_A_ROW}th failed entry in a row, before it is released.
         */
        FAILURES,
        /**
         * A block of the host, at the entry it hit.
         */
        BLOCK
    }

    /**
     * A message of a crawl's stream.
     *
     * @param position    the position: the first 128 bits of the SHA-256 of the entry's URL, as hex
     * @param crawlRecord the entry's record, content key {@code crawl}
     * @param document    the document it stores, content key {@code document}, or {@code null}
     */
    record Message(String position, ObjectNode crawlRecord, byte[] document) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Message(String otherPosition, ObjectNode otherRecord, byte[] otherDocument)
                    && position.equals(otherPosition) && crawlRecord.equals(otherRecord)
                    && Arrays.equals(document, otherDocument);
        }

        @Override
        public int hashCode() {
            return Objects.hash(position, crawlRecord, Arrays.hashCode(document));
        }

        @Override
        public String toString() {
            return crawlRecord.get("url").asText() + " " + crawlRecord.get("outcome").asText()
                    + (crawlRecord.has("code") ? " " + crawlRecord.get("code").asText() : "")
                    + (document == null ? "" : " +document");
        }
    }

    /**
     * What a run gives.
     *
     * @param stream          the messages of the topic, in order
     * @param commits         the commit records of the page topic, in order
     * @param stop            what ended it before F's end, or {@link Stop#NONE}
     * @param stoppedAt       the index in F of the entry a stop came at, or -1
     * @param requests        about how many requests the site gets: one an attempt of each hop
     * @param seedingRequests about how many of them come before the first entry's
     * @param frontier        F's URLs, as far as the run came
     */
    record Simulation(List<Message> stream, List<ObjectNode> commits, Stop stop, int stoppedAt, int requests,
                      int seedingRequests, List<String> frontier) {

        /**
         * Whether the run fails: a block or too many failed entries in a row.
         *
         * @return {@code true} when it does
         */
        boolean fails() {
            return stop == Stop.FAILURES || stop == Stop.BLOCK;
        }
    }

    /**
     * A run of the crawl of a site without a fault.
     *
     * @param shape the site and the crawl
     * @return what it gives
     */
    static Simulation plain(CrawlShape shape) {
        return new Reference(shape, _ -> shape.pages(), List.of(), Integer.MAX_VALUE, false).run();
    }

    /**
     * The first run of a case, with its fault: a stop by request is not one the reference knows, and runs to F's end.
     *
     * @param generated the case
     * @return what it gives
     */
    static Simulation first(GeneratedCrawl generated) {
        Map<String, SitePage> pages = generated.pages(true);
        int limit = generated.fault().kind() == CrawlFault.Kind.ENTRY_LIMIT ? generated.fault().at() : Integer.MAX_VALUE;
        return new Reference(generated.shape(), _ -> pages, List.of(), limit, blocks(generated)).run();
    }

    /**
     * The resume of a case after its first run, on the same topic, without the fault.
     *
     * @param generated the case
     * @param written   the messages the first run wrote
     * @param committed the end of the last batch the first run committed: 0 when it committed none
     * @return what the topic and its page topic hold after the resume
     */
    static Simulation resume(GeneratedCrawl generated, List<Message> written, int committed) {
        Map<String, SitePage> first = generated.pages(true);
        Map<String, SitePage> healthy = generated.pages(false);
        return new Reference(generated.shape(), index -> index < committed ? first : healthy, written,
                Integer.MAX_VALUE, blocks(generated)).run();
    }

    private static boolean blocks(GeneratedCrawl generated) {
        return generated.fault().kind() == CrawlFault.Kind.BLOCK;
    }

    /**
     * The position of a URL on a crawl's stream.
     *
     * @param url the canonical URL
     * @return 32 hex digits
     */
    static String position(String url) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String origin(String url) {
        URI uri = URI.create(url);
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
    }

    // an entry of F
    private record Entry(String url, String found, int depth, String lastmod, boolean overridden, String from) {

        ObjectNode json() {
            ObjectNode node = JSON.objectNode();
            node.put("url", url);
            node.put("found", found);
            node.put("depth", depth);
            if (lastmod != null) {
                node.put("lastmod", lastmod);
            }
            if (overridden) {
                node.put("robots", "overridden");
            }
            if (from != null) {
                node.put("from", from);
            }
            return node;
        }
    }

    // what robots.txt and the override say of a URL
    private enum Verdict {
        ALLOWED, OVERRIDDEN, DISALLOWED
    }

    // a link after the filters that need no frontier: its fate, or null when F decides it
    private record Candidate(String url, String fate, boolean overridden) {
    }

    // what the fetch of an entry gave
    private record Fetch(boolean blocked, String outcome, Integer status, String kind, String code, String finalUrl,
                         List<Candidate> candidates, boolean overridden, byte[] document) {

        static Fetch blocking() {
            return new Fetch(true, null, null, null, null, null, null, false, null);
        }

        static Fetch of(String outcome, Integer status, String code, String finalUrl) {
            return new Fetch(false, outcome, status, null, code, finalUrl, null, false, null);
        }
    }

    private static final class Reference {
        private final CrawlShape shape;
        private final IntFunction<Map<String, SitePage>> site;
        private final List<Message> written;
        private final int limit;
        private final boolean blocks;
        private final long most;
        private final List<Entry> frontier = new ArrayList<>();
        private final Set<String> seen = new HashSet<>();
        private final List<ObjectNode> commits = new ArrayList<>();
        private final List<Message> stream = new ArrayList<>();
        private final Set<String> read = new HashSet<>();
        private final List<ObjectNode> reports = new ArrayList<>();
        private int requests;
        private int seedingRequests;

        Reference(CrawlShape shape, IntFunction<Map<String, SitePage>> site, List<Message> written, int limit,
                  boolean blocks) {
            this.shape = shape;
            this.site = site;
            this.written = written;
            this.limit = limit;
            this.blocks = blocks;
            this.most = shape.most() > 0 ? shape.most() : CrawlShape.MAX_PAGES;
        }

        Simulation run() {
            requests += shape.origins().size();
            seed();
            seedingRequests = requests;
            int start = 0;
            int failed = 0;
            while (start < frontier.size()) {
                int end = Math.min(start + BATCH, frontier.size());
                List<Entry> waiting = new ArrayList<>();
                List<String> finals = new ArrayList<>();
                for (int index = start; index < end; index++) {
                    if (index >= limit) {
                        return end(Stop.LIMIT, index);
                    }
                    Entry entry = frontier.get(index);
                    Fetch fetch = fetch(entry.url(), site.apply(index));
                    if (fetch.blocked()) {
                        return end(Stop.BLOCK, index);
                    }
                    failed = "failed".equals(fetch.outcome()) ? failed + 1 : 0;
                    if (failed >= CrawlShape.FAILURES_IN_A_ROW) {
                        return end(Stop.FAILURES, index);
                    }
                    ObjectNode crawlRecord = decide(entry, fetch, waiting, finals);
                    stream.add(index < written.size() ? written.get(index)
                            : new Message(position(entry.url()), crawlRecord, fetch.document()));
                }
                frontier.addAll(waiting);
                ObjectNode commit = commit();
                commit.putArray("batch").add(start).add(end);
                ArrayNode appended = commit.putArray("appended");
                waiting.forEach(entry -> appended.add(entry.json()));
                if (!finals.isEmpty()) {
                    ArrayNode positions = commit.putArray("seen");
                    finals.forEach(positions::add);
                }
                if (failed > 0) {
                    commit.put("failing", failed);
                }
                commit.put("ended", end == frontier.size());
                commits.add(commit);
                start = end;
            }
            return end(Stop.NONE, -1);
        }

        private Simulation end(Stop stop, int at) {
            return new Simulation(List.copyOf(stream), List.copyOf(commits), stop, at, requests, seedingRequests,
                    frontier.stream().map(Entry::url).toList());
        }

        private ObjectNode commit() {
            ObjectNode commit = JSON.objectNode();
            commit.put("rule", 1);
            commit.put("commit", commits.size() + 1);
            return commit;
        }

        // F's first entries: the crawl's URL, then the entries of its sitemaps; one record, as a made-up site has far
        // fewer than 16 384
        private void seed() {
            Verdict verdict = verdict(CrawlShape.START);
            if (verdict != Verdict.DISALLOWED) {
                offer(new Entry(CrawlShape.START, "start", 0, null, verdict == Verdict.OVERRIDDEN, null));
            }
            seeding:
            for (String source : shape.sitemapSources()) {
                if (CrawlShape.ROBOTS.equals(source)) {
                    for (String origin : shape.origins()) {
                        Robots file = shape.robots().get(origin);
                        for (String listed : file == null ? List.<String>of() : file.sitemaps()) {
                            if (!read(listed, 0, true)) {
                                break seeding;
                            }
                        }
                    }
                } else if (!read(source, 0, false)) {
                    break;
                }
            }
            ObjectNode commit = commit();
            ArrayNode appended = commit.putArray("appended");
            frontier.forEach(entry -> appended.add(entry.json()));
            commit.put("seeded", true);
            if (!reports.isEmpty()) {
                commit.putArray("sitemaps").addAll(reports);
            }
            commit.put("ended", frontier.isEmpty());
            commits.add(commit);
        }

        // one sitemap and the sitemaps of an index after it; false when F is full
        private boolean read(String url, int depth, boolean listed) {
            if (frontier.size() >= most) {
                return false;
            }
            if (!read.add(url)) {
                return true;
            }
            if (!shape.origins().contains(origin(url))) {
                report(url, depth, "out-of-scope", null, null);
                return true;
            }
            if (!listed && verdict(url) == Verdict.DISALLOWED) {
                report(url, depth, "disallowed", null, null);
                return true;
            }
            requests++;
            Sitemap sitemap = shape.sitemaps().get(url);
            if (sitemap == null) {
                report(url, depth, "gone", 404, null);
                return true;
            }
            String host = URI.create(url).getHost();
            List<String> children = new ArrayList<>();
            int given = 0;
            for (int i = 0; i < sitemap.locs().size(); i++) {
                String loc = sitemap.locs().get(i);
                given++;
                if (sitemap.form() == CrawlShape.Form.INDEX) {
                    children.add(loc);
                    continue;
                }
                if (!URI.create(loc).getHost().equals(host) || !inScope(loc)) {
                    continue;
                }
                Verdict verdict = verdict(loc);
                if (verdict == Verdict.DISALLOWED) {
                    continue;
                }
                offer(new Entry(loc, "sitemap", 0, sitemap.lastmods().get(i), verdict == Verdict.OVERRIDDEN, null));
                if (frontier.size() >= most) {
                    report(url, depth, "cut", 200, given);
                    return false;
                }
            }
            report(url, depth, "read", 200, sitemap.locs().size());
            for (String child : children) {
                if (depth >= DEEPEST_INDEX) {
                    report(child, depth + 1, "too-deep", null, null);
                } else if (!read(child, depth + 1, false)) {
                    return false;
                }
            }
            return true;
        }

        private void report(String url, int depth, String outcome, Integer status, Integer entries) {
            ObjectNode report = JSON.objectNode();
            report.put("url", url);
            report.put("depth", depth);
            report.put("outcome", outcome);
            if (status != null) {
                report.put("status", status);
            }
            if (entries != null) {
                report.put("entries", entries);
            }
            reports.add(report);
        }

        private void offer(Entry entry) {
            if (!seen.contains(entry.url()) && frontier.size() < most) {
                seen.add(entry.url());
                frontier.add(entry);
            }
        }

        // an entry's answer, through its redirects: each hop in the scope and where robots.txt allows it
        private Fetch fetch(String url, Map<String, SitePage> pages) {
            String current = url;
            Set<String> visited = new HashSet<>(List.of(url));
            int hops = 0;
            while (true) {
                SitePage page = pages.getOrDefault(current, SitePage.status(404));
                requests++;
                if (blocks && page.status() == CrawlShape.BLOCK_STATUS) {
                    return Fetch.blocking();
                }
                if (page.isRedirect()) {
                    String target = page.target();
                    String code = hops >= MOST_REDIRECTS ? "redirect.too-many"
                            : target.startsWith("http:") ? "redirect.https-to-http"
                            : !inScope(target) ? "crawl.left-scope"
                            : verdict(target) == Verdict.DISALLOWED ? "crawl.disallowed"
                            : !visited.add(target) ? "redirect.loop" : null;
                    if (code != null) {
                        return Fetch.of("redirect", null, code, null);
                    }
                    hops++;
                    current = target;
                    continue;
                }
                String finalUrl = hops > 0 ? current : null;
                if (page.status() >= 500) {
                    requests += ATTEMPTS - 1;
                    return Fetch.of("failed", null, null, null);
                }
                if (page.large()) {
                    return Fetch.of("too-large", null, "response.too-large", null);
                }
                if (page.status() < 200 || page.status() >= 300) {
                    return Fetch.of(page.status() == 404 || page.status() == 410 ? "gone" : "refused", page.status(),
                            null, finalUrl);
                }
                return document(current, page, finalUrl);
            }
        }

        // a document answered: stored, not kept or under noindex, and its links after the filters F does not decide
        private Fetch document(String url, SitePage page, String finalUrl) {
            boolean html = "html".equals(page.kind());
            boolean lifted = shape.override() && url.startsWith(CrawlShape.OVERRIDE);
            boolean[] directives = header(page.xRobots());
            if (html && page.meta() != null) {
                boolean[] meta = tokens(page.meta());
                directives[0] |= meta[0];
                directives[1] |= meta[1];
            }
            List<Candidate> candidates = null;
            boolean nofollowLinks = false;
            if (html && shape.depth() > 0) {
                List<PageLink> found = shape.region() ? page.main() : page.links();
                nofollowLinks = found.stream().anyMatch(PageLink::nofollow);
                candidates = new ArrayList<>();
                for (PageLink link : found) {
                    candidates.add(filter(link, directives[1] && !lifted || link.nofollow() && !lifted));
                }
            }
            boolean overridden = lifted && (directives[0] || directives[1] || nofollowLinks);
            String outcome = directives[0] && !lifted ? "noindex"
                    : !shape.keep() || html || "pdf".equals(page.kind()) ? "stored" : "not-kept";
            return new Fetch(false, outcome, page.status(), page.kind(), null, finalUrl, candidates, overridden,
                    "stored".equals(outcome) ? page.body(url) : null);
        }

        // a link: no URL, out of the scope or under an except, nofollow, or where robots.txt disallows it; else F
        // decides
        private Candidate filter(PageLink link, boolean nofollow) {
            String url = link.target();
            if (url == null) {
                return new Candidate(null, "not-a-url", false);
            }
            if (!inScope(url)) {
                return new Candidate(url, url.startsWith(CrawlShape.START) || shape.files()
                        && url.startsWith(CrawlShape.FILES + "/") ? "excepted" : "out-of-scope", false);
            }
            if (nofollow) {
                return new Candidate(url, "nofollow", false);
            }
            return switch (verdict(url)) {
                case DISALLOWED -> new Candidate(url, "disallowed", false);
                case OVERRIDDEN -> new Candidate(url, null, true);
                case ALLOWED -> new Candidate(url, null, false);
            };
        }

        // the record of an entry, its links' fates decided in the page's order against F, and the links that pass
        // waiting for the batch's commit; the final URL of a redirect is seen first
        private ObjectNode decide(Entry entry, Fetch fetch, List<Entry> waiting, List<String> finals) {
            if (fetch.finalUrl() != null && seen.add(fetch.finalUrl())) {
                finals.add(position(fetch.finalUrl()));
            }
            ObjectNode crawlRecord = JSON.objectNode();
            crawlRecord.put("rule", 1);
            crawlRecord.put("url", entry.url());
            crawlRecord.put("found", entry.found());
            crawlRecord.put("depth", entry.depth());
            if (entry.lastmod() != null) {
                crawlRecord.put("lastmod", entry.lastmod());
            }
            if (entry.from() != null) {
                crawlRecord.put("from", entry.from());
            }
            crawlRecord.put("outcome", fetch.outcome());
            if (fetch.status() != null) {
                crawlRecord.put("status", fetch.status());
            }
            if (fetch.kind() != null) {
                crawlRecord.put("kind", fetch.kind());
            }
            if (fetch.code() != null) {
                crawlRecord.put("code", fetch.code());
            }
            if (entry.overridden() || fetch.overridden()) {
                crawlRecord.put("robots", "overridden");
            }
            if (fetch.candidates() == null) {
                return crawlRecord;
            }
            int depth = entry.depth() + 1;
            int appended = 0;
            ObjectNode links = crawlRecord.putObject("links");
            links.put("total", fetch.candidates().size());
            ArrayNode listed = links.putArray("listed");
            for (Candidate candidate : fetch.candidates()) {
                String fate = candidate.fate();
                if (fate == null) {
                    if (seen.contains(candidate.url())) {
                        fate = "seen";
                    } else if (depth > shape.depth() || appended >= MOST_NEW
                            || frontier.size() + waiting.size() >= most) {
                        fate = depth > shape.depth() ? "too-deep" : "cut";
                    } else {
                        seen.add(candidate.url());
                        waiting.add(new Entry(candidate.url(), "link", depth, null, candidate.overridden(),
                                position(entry.url())));
                        appended++;
                        fate = "followed";
                    }
                }
                ObjectNode link = listed.addObject();
                if (candidate.url() != null) {
                    link.put("url", candidate.url());
                }
                link.put("fate", fate);
            }
            return crawlRecord;
        }

        private boolean inScope(String url) {
            if (url.startsWith(CrawlShape.START)) {
                return !shape.except() || !url.startsWith(CrawlShape.EXCEPT);
            }
            return shape.files() && url.startsWith(CrawlShape.FILES + "/");
        }

        // what the robots.txt of a URL's origin and the override say of it; an origin without a file allows all
        private Verdict verdict(String url) {
            String origin = origin(url);
            Robots file = shape.robots().get(origin);
            String path = url.substring(origin.length());
            if (file == null || file.disallow().stream().noneMatch(path::startsWith)) {
                return Verdict.ALLOWED;
            }
            return shape.override() && url.startsWith(CrawlShape.OVERRIDE) ? Verdict.OVERRIDDEN : Verdict.DISALLOWED;
        }

        // the noindex and nofollow of an X-Robots-Tag: for every agent, or for data-collector
        private static boolean[] header(String value) {
            if (value == null) {
                return new boolean[2];
            }
            int colon = value.indexOf(':');
            if (colon > 0) {
                return "data-collector".equals(value.substring(0, colon).strip().toLowerCase(Locale.ROOT))
                        ? tokens(value.substring(colon + 1)) : new boolean[2];
            }
            return tokens(value);
        }

        private static boolean[] tokens(String content) {
            boolean[] directives = new boolean[2];
            for (String token : content.split(",")) {
                switch (token.strip().toLowerCase(Locale.ROOT)) {
                    case "noindex" -> directives[0] = true;
                    case "nofollow" -> directives[1] = true;
                    case "none" -> {
                        directives[0] = true;
                        directives[1] = true;
                    }
                    default -> {
                        // another directive says nothing to a crawl
                    }
                }
            }
            return directives;
        }
    }
}
