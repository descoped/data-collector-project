package io.descoped.dc.connector.sharepoint.sites;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The batch of a site in a pass: its record and the records of its drives, each written only when its JSON changed
 * since a pass wrote it ({@code site:{siteId}:{hash}}, {@code drive:{driveId}:{hash}}); a {@code gone} record for each
 * drive its state had and Graph no longer lists; and a commit of the site's part, which holds the hash of its record
 * and its drives with theirs. A site whose part this pass committed already is not listed again: its drives are those
 * of its part.
 */
public final class SiteBatch {

    private SiteBatch() {
    }

    /**
     * Which drives of a site the text reads.
     *
     * @param all   every drive
     * @param names without {@code all}: the drives' names; empty for none
     */
    public record Drives(boolean all, Set<String> names) {

        /**
         * Creates the wish, with a copy of the names.
         *
         * @param all   every drive
         * @param names the names
         */
        public Drives {
            names = Set.copyOf(names);
        }
    }

    /**
     * Writes the batch of a site, when this pass has not, and gives its drives.
     *
     * @param graph  Graph
     * @param site   the site
     * @param pass   the pass
     * @param drives which drives
     * @return the ids of the site's drives, sorted
     * @throws InterruptedException when the run was stopped
     */
    public static List<String> write(Graph graph, Discovery.Site site, long pass, Drives drives)
            throws InterruptedException {
        WalkContext context = graph.context();
        String part = Parts.site(site.id());
        JsonNode state = context.state().part(part).map(Graph::json).orElse(null);
        if (state != null && state.path("pass").asLong() == pass) {
            List<String> ids = new ArrayList<>();
            state.path("drives").fieldNames().forEachRemaining(ids::add);
            return ids;
        }
        TreeMap<String, Graph.Listed> listed = new TreeMap<>();
        for (Graph.Listed drive : graph.list("/sites/" + site.id() + "/drives", "the drives of a site")) {
            String name = drive.resource().path("name").asText();
            if (drives.all() || drives.names().contains(name)) {
                listed.put(drive.resource().path("id").asText(), drive);
            }
        }
        String hash = Graph.hash(site.json());
        if (state == null || !hash.equals(state.path("hash").asText())) {
            StreamSlot record = context.expect(Parts.site(site.id()) + ":" + hash);
            record.entry("site", Graph.bytes(site.json()), site.from());
            record.done();
        }
        JsonNode before = state == null ? Graph.object() : state.path("drives");
        ObjectNode now = Graph.object();
        now.put("pass", pass);
        now.put("hash", hash);
        ObjectNode hashes = now.putObject("drives");
        for (Map.Entry<String, Graph.Listed> drive : listed.entrySet()) {
            String driveHash = Graph.hash(drive.getValue().resource());
            if (!driveHash.equals(before.path(drive.getKey()).asText())) {
                StreamSlot record = context.expect(Parts.drive(drive.getKey()) + ":" + driveHash);
                record.entry("drive", Graph.bytes(drive.getValue().resource()), drive.getValue().from());
                record.done();
            }
            hashes.put(drive.getKey(), driveHash);
        }
        PartChanges changes = PartChanges.none();
        for (Iterator<String> ids = before.fieldNames(); ids.hasNext(); ) {
            String id = ids.next();
            if (!listed.containsKey(id)) {
                changes = changes.remove(gone(context, Parts.drive(id), pass, "drive", id));
            }
        }
        context.commit(changes.put(part, now.toString()));
        return List.copyOf(listed.keySet());
    }

    /**
     * Writes the record of a part gone from Graph: a site or a drive the state had and Graph no longer lists.
     *
     * @param context the walk's context
     * @param part    the part
     * @param pass    the pass
     * @param kind    {@code site} or {@code drive}
     * @param id      its id
     * @return the part, which the commit removes
     */
    public static String gone(WalkContext context, String part, long pass, String kind, String id) {
        StreamSlot gone = context.expect(Parts.gone(part, pass));
        ObjectNode record = Graph.object();
        record.put(kind, id);
        gone.record("gone", Graph.bytes(record));
        gone.done();
        return part;
    }
}
