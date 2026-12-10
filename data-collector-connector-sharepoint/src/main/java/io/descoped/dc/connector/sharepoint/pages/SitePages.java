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

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A site's pages in a pass: the listing of its site pages ({@code /pages/microsoft.graph.sitePage}, sorted by name),
 * page by page of the listing, each a batch; and in it each page new or changed since the pass before, by its
 * {@code eTag}, fetched at once with its {@code canvasLayout} (its sections, columns and web parts, the text parts'
 * {@code innerHtml}) under {@code page} at {@code page:{siteId}/{pageId}:{eTag}}. Each page is a part of its own
 * ({@code page:{siteId}/{pageId}}, its eTag), so a site of any number of pages keeps its state, and the listing is
 * never held whole. A page whose part the state has and the listing no longer gives is gone: a record at
 * {@code page:{siteId}/{pageId}:gone:{pass}}, its part removed. The part {@code pages:{siteId}} holds the pass that
 * read the pages last, so a pass reads them once.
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
        graph.pages(at + "/microsoft.graph.sitePage", "the pages of a site", listed -> {
            PartChanges changes = PartChanges.none();
            try (WalkTasks tasks = context.tasks()) {
                for (Graph.Listed each : listed) {
                    String id = each.resource().path("id").asText();
                    seen.add(id);
                    String eTag = Graph.text(each.resource(), "eTag");
                    String tag = eTag != null ? eTag.replace("\"", "") : Graph.hash(each.resource());
                    String pagePart = Parts.page(siteId, id);
                    String now = Graph.object().put("tag", tag).toString();
                    if (context.state().part(pagePart).map(now::equals).orElse(false)) {
                        continue;
                    }
                    changes = changes.put(pagePart, now);
                    StreamSlot slot = context.expect("page:" + siteId + "/" + id + ":" + tag);
                    if (slot.repeated()) {
                        slot.done();
                        continue;
                    }
                    tasks.fork(() -> {
                        Answer page = graph.get(at + "/" + id + "/microsoft.graph.sitePage?$expand=canvasLayout");
                        if (page.status() == 404) {
                            slot.record("page-gone", "{}".getBytes(StandardCharsets.UTF_8));
                        } else if (page.status() == 200) {
                            slot.document("page", page);
                        } else {
                            throw Graph.failed(Codes.REFUSED, "a site page", page);
                        }
                        slot.done();
                    });
                }
                tasks.join();
            }
            context.commit(changes);
        });
        PartChanges changes = PartChanges.none();
        int removed = 0;
        for (String gone : gonePages(context, siteId, seen)) {
            changes = changes.remove(Parts.page(siteId, gone));
            StreamSlot slot = context.expect(Parts.gone(Parts.page(siteId, gone), pass));
            slot.record("gone", Graph.bytes(Graph.object().put("page", gone)));
            slot.done();
            if (++removed % GONE_BATCH == 0) {
                context.commit(changes);
                changes = PartChanges.none();
            }
        }
        context.commit(changes.put(part, Graph.object().put("pass", pass).toString()));
    }

    // the ids of the pages whose parts the state has and the listing did not give, sorted
    private static List<String> gonePages(WalkContext context, String siteId, Set<String> seen) {
        String prefix = Parts.pagesOf(siteId);
        return context.state().parts().stream().filter(key -> key.startsWith(prefix))
                .map(key -> key.substring(prefix.length())).filter(id -> !seen.contains(id)).sorted().toList();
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
