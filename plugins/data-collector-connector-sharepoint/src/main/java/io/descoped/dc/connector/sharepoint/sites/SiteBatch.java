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
import java.util.TreeSet;
import java.util.function.UnaryOperator;

/**
 * The batch of a site in a pass: its record and the records of its drives and its lists, each written only when its
 * JSON changed since a pass wrote it ({@code site:{siteId}:{hash}}, {@code drive:{driveId}:{hash}},
 * {@code list:{siteId}/{listId}:{hash}}); for each drive or list its state had and the pass does not read, a record
 * {@code gone} when Graph no longer lists it, or {@code unread} when Graph still does and the text no longer reads it
 * (a narrower {@code drives} or {@code lists}), so a consumer is never told something is gone that is not; and a
 * commit of the site's part, which holds the hash of its record and its drives and lists with theirs. A site whose part this pass committed already is not listed again: its drives and lists are those of its
 * part.
 * <p>
 * A list is read as a list when it is neither a document library ({@code documentLibrary}), which is read as a drive,
 * nor the library of the site's pages ({@code webPageLibrary}), which are read as pages. Lists with the {@code system}
 * facet are not listed: Graph hides them unless asked.
 */
public final class SiteBatch {

    private static final Set<String> NOT_LISTS = Set.of("documentLibrary", "webPageLibrary");

    private SiteBatch() {
    }

    /**
     * Which drives or lists of a site the text reads.
     *
     * @param all   every one
     * @param names without {@code all}: their names; empty for none
     */
    public record Named(boolean all, Set<String> names) {

        /**
         * Creates the wish, with a copy of the names.
         *
         * @param all   every one
         * @param names the names
         */
        public Named {
            names = Set.copyOf(names);
        }

        /**
         * Whether none is read.
         *
         * @return whether none is
         */
        public boolean none() {
            return !all && names.isEmpty();
        }

        boolean wants(String... any) {
            if (all) {
                return true;
            }
            for (String name : any) {
                if (name != null && names.contains(name)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * The drives and the lists of a site the pass reads, each sorted by id.
     *
     * @param drives the drives
     * @param lists  the lists
     */
    public record Contents(List<String> drives, List<String> lists) {
    }

    /**
     * Writes the batch of a site, when this pass has not, and gives its drives and lists.
     *
     * @param graph  Graph
     * @param site   the site
     * @param pass   the pass
     * @param drives which drives
     * @param lists  which lists
     * @return the ids of the site's drives and lists, sorted
     * @throws InterruptedException when the run was stopped
     */
    public static Contents write(Graph graph, Discovery.Site site, long pass, Named drives, Named lists)
            throws InterruptedException {
        WalkContext context = graph.context();
        String part = Parts.site(site.id());
        JsonNode state = context.state().part(part).map(Graph::json).orElse(null);
        if (state != null && state.path("pass").asLong() == pass) {
            return new Contents(ids(state.path("drives")), ids(state.path("lists")));
        }
        JsonNode beforeDrives = state == null ? Graph.object() : state.path("drives");
        JsonNode beforeLists = state == null ? Graph.object() : state.path("lists");
        // what Graph lists, also what the text no longer reads when the state has any: so a record tells gone apart
        // from unread
        TreeMap<String, Graph.Listed> listedDrives = new TreeMap<>();
        Set<String> inGraphDrives = new TreeSet<>();
        if (!drives.none() || !beforeDrives.isEmpty()) {
            for (Graph.Listed drive : graph.list("/sites/" + site.id() + "/drives", "the drives of a site")) {
                String id = drive.resource().path("id").asText();
                inGraphDrives.add(id);
                if (drives.wants(drive.resource().path("name").asText())) {
                    listedDrives.put(id, drive);
                }
            }
        }
        TreeMap<String, Graph.Listed> listedLists = new TreeMap<>();
        Set<String> inGraphLists = new TreeSet<>();
        if (!lists.none() || !beforeLists.isEmpty()) {
            for (Graph.Listed list : graph.list("/sites/" + site.id() + "/lists", "the lists of a site")) {
                JsonNode resource = list.resource();
                if (!NOT_LISTS.contains(resource.path("list").path("template").asText())) {
                    inGraphLists.add(resource.path("id").asText());
                    if (lists.wants(Graph.text(resource, "displayName"), Graph.text(resource, "name"))) {
                        listedLists.put(resource.path("id").asText(), list);
                    }
                }
            }
        }
        String hash = Graph.hash(site.json());
        if (state == null || !hash.equals(state.path("hash").asText())) {
            StreamSlot record = context.expect(Parts.site(site.id()) + ":" + hash);
            record.entry("site", Graph.bytes(site.json()), site.from());
            record.done();
        }
        ObjectNode now = Graph.object();
        now.put("pass", pass);
        now.put("hash", hash);
        records(context, listedDrives, beforeDrives, now.putObject("drives"), "drive", Parts::drive);
        records(context, listedLists, beforeLists, now.putObject("lists"), "list", id -> Parts.list(site.id(), id));
        PartChanges changes = PartChanges.none();
        for (Iterator<String> ids = beforeDrives.fieldNames(); ids.hasNext(); ) {
            String id = ids.next();
            if (!listedDrives.containsKey(id)) {
                changes = changes.remove(left(context, Parts.drive(id), pass, "drive", id,
                        inGraphDrives.contains(id)));
            }
        }
        for (Iterator<String> ids = beforeLists.fieldNames(); ids.hasNext(); ) {
            String id = ids.next();
            if (!listedLists.containsKey(id)) {
                changes = changes.remove(left(context, Parts.list(site.id(), id), pass, "list", id,
                        inGraphLists.contains(id)));
            }
        }
        context.commit(changes.put(part, now.toString()));
        return new Contents(List.copyOf(listedDrives.keySet()), List.copyOf(listedLists.keySet()));
    }

    // the record of each drive or list whose JSON changed, and the hash of each in the site's part
    private static void records(WalkContext context, Map<String, Graph.Listed> listed, JsonNode before,
                                ObjectNode hashes, String kind, UnaryOperator<String> part) {
        for (Map.Entry<String, Graph.Listed> each : listed.entrySet()) {
            String hash = Graph.hash(each.getValue().resource());
            if (!hash.equals(before.path(each.getKey()).asText())) {
                StreamSlot record = context.expect(part.apply(each.getKey()) + ":" + hash);
                record.entry(kind, Graph.bytes(each.getValue().resource()), each.getValue().from());
                record.done();
            }
            hashes.put(each.getKey(), hash);
        }
    }

    private static List<String> ids(JsonNode hashes) {
        List<String> ids = new ArrayList<>();
        hashes.fieldNames().forEachRemaining(ids::add);
        return ids;
    }

    /**
     * Writes the record of a part gone from Graph: a site, a drive or a list the state had and Graph no longer lists.
     *
     * @param context the walk's context
     * @param part    the part
     * @param pass    the pass
     * @param kind    {@code site}, {@code drive} or {@code list}
     * @param id      its id
     * @return the part, which the commit removes
     */
    public static String gone(WalkContext context, String part, long pass, String kind, String id) {
        return left(context, part, pass, kind, id, false);
    }

    /**
     * Writes the record of a part the pass no longer reads: {@code gone} when Graph no longer gives it, {@code unread}
     * when Graph still does and the text no longer reads it.
     *
     * @param context the walk's context
     * @param part    the part
     * @param pass    the pass
     * @param kind    {@code site}, {@code drive}, {@code list} or {@code pages}
     * @param id      its id
     * @param exists  whether Graph still gives it
     * @return the part, which the commit removes
     */
    public static String left(WalkContext context, String part, long pass, String kind, String id, boolean exists) {
        StreamSlot slot = context.expect(exists ? Parts.unread(part, pass) : Parts.gone(part, pass));
        ObjectNode record = Graph.object();
        record.put(kind, id);
        slot.record(exists ? "unread" : "gone", Graph.bytes(record));
        slot.done();
        return part;
    }
}
