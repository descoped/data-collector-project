package io.descoped.dc.connector.sharepoint.pages;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;
import io.descoped.dc.connector.sharepoint.sites.SiteBatch;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A site's pages in a pass: the listing of its site pages ({@code /pages/microsoft.graph.sitePage}, sorted by name),
 * page by page of the listing, each a batch; and in it each page new or changed since the pass before, by its
 * {@code eTag}, fetched at once with its {@code canvasLayout} (its sections, columns and web parts, the text parts'
 * {@code innerHtml}) under {@code page} at {@code page:{siteId}/{pageId}:{eTag}}. Each page is a part of its own
 * ({@code page:{siteId}/{pageId}}, its eTag), so a site of any number of pages keeps its state, and the listing is
 * never held whole. A page whose part the state has and the listing no longer gives is gone: a record at
 * {@code page:{siteId}/{pageId}:gone:{pass}}, its part removed. The part {@code pages:{siteId}} holds the pass that
 * read the pages last, so a pass reads them once. A page Graph lists and answers {@code 404} gets a record
 * {@code page-gone} and keeps the state it had, so the next pass asks for it again.
 */
public final class SitePages {

    // the most parts one commit removes
    private static final int GONE_BATCH = 256;

    private SitePages() {
    }

    /**
     * Walks a site's pages in a pass, when this pass has not.
     *
     * @param graph  Graph
     * @param siteId the site
     * @param pass   the pass
     * @throws InterruptedException when the run was stopped
     */
    public static void walk(Graph graph, String siteId, long pass) throws InterruptedException {
        WalkContext context = graph.context();
        String part = Parts.pages(siteId);
        JsonNode state = context.state().part(part).map(Graph::json).orElse(null);
        if (state != null && state.path("pass").asLong() == pass) {
            return;
        }
        String at = "/sites/" + siteId + "/pages";
        Set<String> seen = new HashSet<>();
        graph.pages(at + "/microsoft.graph.sitePage", "the pages of a site",
                listed -> read(graph, siteId, at, seen, listed));
        PartChanges rest = removeGone(context, siteId, pass, gonePages(context, siteId, seen));
        context.commit(rest.put(part, Graph.object().put("pass", pass).toString()));
    }

    // a page of the listing: each page whose eTag is new is stored, the others' parts are left as they are
    private static void read(Graph graph, String siteId, String at, Set<String> seen, List<Graph.Listed> listed)
            throws InterruptedException {
        WalkContext context = graph.context();
        Map<String, String> tags = new LinkedHashMap<>();
        Set<String> missing = ConcurrentHashMap.newKeySet();
        try (WalkTasks tasks = context.tasks()) {
            for (Graph.Listed each : listed) {
                String id = each.resource().path("id").asText();
                seen.add(id);
                String tag = Graph.tag(each.resource());
                String pagePart = Parts.page(siteId, id);
                String now = Graph.object().put("tag", tag).toString();
                if (context.state().part(pagePart).map(now::equals).orElse(false)) {
                    continue;
                }
                tags.put(pagePart, now);
                StreamSlot slot = context.expect("page:" + siteId + "/" + id + ":" + tag);
                if (slot.repeated()) {
                    slot.done();
                } else {
                    tasks.fork(() -> fetch(graph, at + "/" + id, slot, pagePart, missing));
                }
            }
            tasks.join();
        }
        PartChanges changes = PartChanges.none();
        for (Map.Entry<String, String> tag : tags.entrySet()) {
            if (!missing.contains(tag.getKey())) {
                changes = changes.put(tag.getKey(), tag.getValue());
            }
        }
        context.commit(changes);
    }

    // a page with its canvas layout: stored, or recorded as gone when Graph no longer has it
    private static void fetch(Graph graph, String page, StreamSlot slot, String pagePart, Set<String> missing)
            throws InterruptedException {
        Answer answer = graph.get(page + "/microsoft.graph.sitePage?$expand=canvasLayout");
        if (answer.status() == 404) {
            missing.add(pagePart);
            slot.record("page-gone", "{}".getBytes(StandardCharsets.UTF_8));
        } else if (answer.status() == 200) {
            slot.document("page", answer);
        } else {
            throw Graph.failed(Codes.REFUSED, "a site page", answer);
        }
        slot.done();
    }

    // the pages the state has and the listing did not give: a record of each, and its part removed, in commits of a
    // bounded size; what the last commit would hold is given back, to go in the commit of the pass's part
    private static PartChanges removeGone(WalkContext context, String siteId, long pass, List<String> gone)
            throws InterruptedException {
        PartChanges changes = PartChanges.none();
        int removed = 0;
        for (String id : gone) {
            changes = changes.remove(Parts.page(siteId, id));
            StreamSlot slot = context.expect(Parts.gone(Parts.page(siteId, id), pass));
            slot.record("gone", Graph.bytes(Graph.object().put("page", id)));
            slot.done();
            if (++removed % GONE_BATCH == 0) {
                context.commit(changes);
                changes = PartChanges.none();
            }
        }
        return changes;
    }

    // the ids of the pages whose parts the state has and the listing did not give, sorted
    private static List<String> gonePages(WalkContext context, String siteId, Set<String> seen) {
        String prefix = Parts.pagesOf(siteId);
        return context.state().parts().stream().filter(key -> key.startsWith(prefix))
                .map(key -> key.substring(prefix.length())).filter(id -> !seen.contains(id)).sorted().toList();
    }

    /**
     * Removes the parts of a site's pages when the text no longer reads them ({@code site-pages none}): a record
     * {@code pages:{siteId}:unread:{pass}}, then the parts, in commits of a bounded size. Nothing when the state has
     * none.
     *
     * @param context the walk's context
     * @param siteId  the site
     * @param pass    the pass
     */
    public static void unread(WalkContext context, String siteId, long pass) {
        List<String> parts = parts(context, siteId);
        if (!parts.isEmpty()) {
            SiteBatch.left(context, Parts.pages(siteId), pass, "pages", siteId, true);
            remove(context, parts, PartChanges.none());
        }
    }

    /**
     * Removes parts in commits of at most 256 parts each, the first with the changes given.
     *
     * @param context the walk's context
     * @param parts   the parts
     * @param first   the changes of the first commit
     */
    public static void remove(WalkContext context, List<String> parts, PartChanges first) {
        PartChanges changes = first;
        for (int n = 0; n < parts.size(); n++) {
            changes = changes.remove(parts.get(n));
            if ((n + 1) % GONE_BATCH == 0) {
                context.commit(changes);
                changes = PartChanges.none();
            }
        }
        if (!changes.isEmpty()) {
            context.commit(changes);
        }
    }

    /**
     * The parts of a site's pages, for a site gone: the part of its pages and each page's.
     *
     * @param context the walk's context
     * @param siteId  the site
     * @return the keys of the parts the state has, sorted
     */
    public static List<String> parts(WalkContext context, String siteId) {
        String prefix = Parts.pagesOf(siteId);
        String part = Parts.pages(siteId);
        return context.state().parts().stream().filter(key -> key.startsWith(prefix) || key.equals(part)).sorted()
                .toList();
    }
}
