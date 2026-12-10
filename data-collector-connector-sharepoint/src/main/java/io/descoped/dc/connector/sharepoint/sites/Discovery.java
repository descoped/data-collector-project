package io.descoped.dc.connector.sharepoint.sites;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.TreeMap;

/**
 * The sites of a pass, found before anything is written: every site the app can read ({@code getAllSites}, with
 * personal sites or without them), or the sites the text lists, each by its path; then each site's subsites, depth
 * first. The same site is never taken twice, and the sites are sorted by id, so that a run that goes on and the next
 * pass walk them in the same order, however Graph pages its listing.
 */
public final class Discovery {

    /**
     * A site found, with its JSON as Graph gave it and the answer it came in.
     *
     * @param id   the site's id
     * @param json the site
     * @param from the answer
     */
    public record Site(String id, JsonNode json, Answer from) {
    }

    /**
     * Which sites the text reads.
     *
     * @param all            every site the app can read
     * @param exceptPersonal with {@code all}: without personal sites (OneDrive)
     * @param urls           without {@code all}: the sites' URLs
     */
    public record Wanted(boolean all, boolean exceptPersonal, List<String> urls) {

        /**
         * Creates the wish, with a copy of the URLs.
         *
         * @param all            every site
         * @param exceptPersonal without personal sites
         * @param urls           the listed sites
         */
        public Wanted {
            urls = List.copyOf(urls);
        }
    }

    private Discovery() {
    }

    /**
     * The sites of a pass, sorted by id.
     *
     * @param graph  Graph
     * @param wanted which sites
     * @return the sites
     * @throws InterruptedException when the run was stopped
     */
    public static List<Site> sites(Graph graph, Wanted wanted) throws InterruptedException {
        TreeMap<String, Site> found = new TreeMap<>();
        Deque<Site> unread = new ArrayDeque<>();
        if (wanted.all()) {
            Answer first = graph.get("/sites/getAllSites");
            if (first.status() == 403) {
                throw Graph.failed(Codes.SITES_ALL_REFUSED, "the listing of every site", first);
            }
            for (Graph.Listed listed : listing(graph, first)) {
                JsonNode site = listed.resource();
                if (!(wanted.exceptPersonal() && site.path("isPersonalSite").asBoolean())) {
                    add(found, unread, new Site(site.path("id").asText(), site, listed.from()));
                }
            }
        } else {
            for (String url : wanted.urls()) {
                Answer answer = graph.get(byPath(url));
                if (answer.status() == 404) {
                    throw Graph.failed(Codes.SITE_NOT_FOUND, "a listed site", answer);
                }
                if (answer.status() != 200) {
                    throw Graph.failed(Codes.REFUSED, "a listed site", answer);
                }
                JsonNode site = Graph.json(answer);
                add(found, unread, new Site(site.path("id").asText(), site, answer));
            }
        }
        while (!unread.isEmpty()) {
            Site site = unread.pop();
            if (site.json().path("isPersonalSite").asBoolean()) {
                continue;
            }
            for (Graph.Listed listed : graph.list("/sites/" + site.id() + "/sites", "the subsites of a site")) {
                JsonNode subsite = listed.resource();
                add(found, unread, new Site(subsite.path("id").asText(), subsite, listed.from()));
            }
        }
        return List.copyOf(found.values());
    }

    // the first page read, and the pages after it
    private static List<Graph.Listed> listing(Graph graph, Answer first) throws InterruptedException {
        if (first.status() != 200) {
            throw Graph.failed(Codes.REFUSED, "the listing of every site", first);
        }
        JsonNode page = Graph.json(first);
        List<Graph.Listed> listed = new java.util.ArrayList<>();
        for (JsonNode site : page.path("value")) {
            listed.add(new Graph.Listed(site, first));
        }
        String next = Graph.text(page, Graph.NEXT_LINK);
        if (next != null) {
            listed.addAll(graph.list(next, "the listing of every site"));
        }
        return listed;
    }

    private static void add(TreeMap<String, Site> found, Deque<Site> unread, Site site) {
        if (!site.id().isEmpty() && found.putIfAbsent(site.id(), site) == null) {
            unread.push(site);
        }
    }

    /**
     * The path of Graph's request for a site by its URL: {@code /sites/{hostname}:/{path}}, or
     * {@code /sites/{hostname}} for the root site of a host.
     *
     * @param url the site's URL, {@code https://contoso.sharepoint.com/sites/hr}
     * @return the path
     */
    public static String byPath(String url) {
        URI uri = URI.create(url);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return "/sites/" + uri.getHost() + (path.isEmpty() ? "" : ":" + path);
    }
}
