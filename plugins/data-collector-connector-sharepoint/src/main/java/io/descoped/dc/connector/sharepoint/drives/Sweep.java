package io.descoped.dc.connector.sharepoint.drives;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.connector.sharepoint.graph.Commits;
import io.descoped.dc.connector.sharepoint.graph.DeltaPart;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

/**
 * A drive's permissions read again for every item, when a folder's sharing changed in the pass: Microsoft's
 * documentation of the delta says an item appears marked when its sharing changed, and leaves open whether the items
 * below a folder whose sharing changed appear marked too, so the walk does not rely on it. The drive is listed from its
 * start, by a part of its own ({@code sweep:{driveId}}, which a run stopped goes on from), and for each item that is not
 * deleted only {@code {position}/permissions} is written, never the item or its content, which this pass wrote or an
 * earlier one did. A place the pass asked for before, as the delta did for an item it gave, stores nothing again.
 * The drive's part keeps {@value #OWED} from the page that met the folder until the sweep ends, or until a pass that
 * does not need it ({@link #forget}): one that lists the drive from its start reads every permission anyway, and one
 * below the level {@code files} stores none of the items', so a debt left from before is not paid later, at a level
 * that is raised again, with a sweep of an old pass.
 */
final class Sweep {

    /**
     * The field of a drive's part that says its permissions are owed a sweep, with the pass.
     */
    static final String OWED = "sweep";

    private Sweep() {
    }

    /**
     * Drops what a sweep owed or begun leaves, when this pass does not sweep: the debt in the drive's part and the
     * sweep's own part. A debt dropped unpaid (a pass below the level {@code files} sweeps nothing) also lowers the
     * level its delta link is kept for to this pass's, so that a pass at a higher level lists the drive again and reads
     * each permission, as the sweep would have.
     *
     * @param graph   Graph
     * @param driveId the drive
     * @param level   this pass's level
     * @throws InterruptedException when the run was stopped
     */
    static void forget(Graph graph, String driveId, Access.Level level) throws InterruptedException {
        WalkContext context = graph.context();
        String drive = Parts.drive(driveId);
        String part = Parts.sweep(driveId);
        ObjectNode state = context.state().part(drive).map(Graph::json).orElse(null) instanceof ObjectNode held
                && held.has(OWED) ? held.deepCopy() : null;
        boolean begun = context.state().part(part).isPresent();
        if (state == null && !begun) {
            return;
        }
        Commits commits = new Commits(context);
        if (state != null) {
            state.remove(OWED);
            if (level != Access.Level.FILES) {
                if (level.mode() == null) {
                    state.remove("perm");
                } else {
                    state.put("perm", level.mode());
                }
            }
            commits.put(drive, state.toString());
        }
        if (begun) {
            commits.remove(part);
        }
        commits.flush();
    }

    /**
     * Sweeps the drive's permissions when the drive's part says they are owed, and ends the sweep.
     *
     * @param graph   Graph
     * @param driveId the drive
     * @param pass    the pass
     * @param urls    whether the URL of an anonymous link is stored
     * @throws InterruptedException when the run was stopped
     */
    static void run(Graph graph, String driveId, long pass, boolean urls) throws InterruptedException {
        WalkContext context = graph.context();
        String drive = Parts.drive(driveId);
        if (!(context.state().part(drive).map(Graph::json).orElse(null) instanceof ObjectNode owing)
                || !owing.has(OWED)) {
            return;
        }
        String part = Parts.sweep(driveId);
        new DeltaPart(graph, part, "/drives/" + driveId + "/root/delta", pass, true,
                "a drive's delta for its permissions").walk((page, json) -> {
                    try (WalkTasks tasks = context.tasks()) {
                        for (JsonNode item : json.path("value")) {
                            if (!item.has("deleted")) {
                                String id = item.path("id").asText();
                                Access.store(context, tasks, graph, "/drives/" + driveId + "/items/" + id,
                                        "item:" + driveId + "/" + id + ":" + Graph.tag(item), urls);
                            }
                        }
                        tasks.join();
                    }
                });
        // the sweep is done: the drive's part, as it is now, without the debt, and the sweep's own part gone
        ObjectNode paid = owing.deepCopy();
        paid.remove(OWED);
        Commits commits = new Commits(context);
        commits.put(drive, paid.toString());
        commits.remove(part);
        commits.flush();
    }
}
