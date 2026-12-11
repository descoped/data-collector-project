package io.descoped.dc.connector.sharepoint.lists;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.connector.sharepoint.graph.DeltaPart;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

/**
 * A list's part of a pass: its item delta ({@code listItem: delta}, with each item's {@code fields}) through
 * {@link DeltaPart}, page by page, each page a batch. Each item is an entry at
 * {@code listitem:{siteId}/{listId}/{itemId}:{eTag}}, with the item as Graph gave it under {@code listitem}; a deleted
 * item is at {@code listitem:{siteId}/{listId}/{itemId}:deleted:{pass}}. A list's delta takes no time, so a delta link
 * Graph answers {@code 410} lists the list again from its start ({@code sharepoint.resync}). A list item's attachments
 * are not read: Graph v1.0 has no request for them.
 */
public final class ListWalk {

    private ListWalk() {
    }

    /**
     * Walks a list's part of a pass.
     *
     * @param graph  Graph
     * @param siteId the list's site
     * @param listId the list
     * @param pass   the pass
     * @throws InterruptedException when the run was stopped
     */
    public static void walk(Graph graph, String siteId, String listId, long pass) throws InterruptedException {
        WalkContext context = graph.context();
        DeltaPart delta = new DeltaPart(graph, Parts.list(siteId, listId),
                "/sites/" + siteId + "/lists/" + listId + "/items/delta?$expand=fields", pass, false, "a list's delta");
        delta.walk((page, json) -> {
            for (JsonNode item : json.path("value")) {
                boolean deleted = item.has("deleted");
                String eTag = Graph.text(item, "eTag");
                String version = deleted ? "deleted:" + pass
                        : eTag != null ? eTag.replace("\"", "") : Graph.hash(item);
                StreamSlot slot = context.expect("listitem:" + siteId + "/" + listId + "/" + item.path("id").asText()
                        + ":" + version);
                slot.entry("listitem", Graph.bytes(item), page);
                slot.done();
            }
        });
    }
}
