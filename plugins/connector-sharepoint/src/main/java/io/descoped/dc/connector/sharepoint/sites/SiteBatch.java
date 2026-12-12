package io.descoped.dc.connector.sharepoint.sites;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.connector.sharepoint.graph.Commits;
import io.descoped.dc.connector.sharepoint.graph.DeltaPart;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.UnaryOperator;

/**
 * The batch of a site in a pass: its record and the records of its drives and its lists, each written only when its
 * JSON changed since a pass wrote it ({@code site:{siteId}:{hash}}, {@code drive:{driveId}:{hash}},
 * {@code list:{siteId}/{listId}:{hash}}); for each drive or list its state had and the pass does not read, a record
 * {@code gone} when Graph no longer lists it, or {@code unread} when Graph still does and the text no longer reads it
 * (a narrower {@code drives} or {@code lists}), so a consumer is never told something is gone that is not.
 * <p>
 * The hash of a drive's or a list's record is kept in the part of that drive or list, with its site ({@link Held}),
 * so a site of any number of drives and lists keeps a state of its own for each; the site's part holds the hash of
 * its own record and the pass that listed its drives and lists. The batch is committed in steps of
 * {@value Commits#MOST} parts: a run stopped among them lists the site again and goes on, each record whose hash its
 * part has already written once. A site whose part this pass committed already is not listed again: its drives and
 * lists are the parts it has.
 * <p>
 * A list is read as a list when it is neither a document library ({@code documentLibrary}), which is read as a drive,
 * nor the library of the site's pages ({@code webPageLibrary}), which are read as pages. Lists with the {@code system}
 * facet are not listed: Graph hides them unless asked.
 */
public final class SiteBatch {

    private static final String DRIVE = "drive";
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
     * @param held   the drives and lists the state had when the run began
     * @return the ids of the site's drives and lists, sorted
     * @throws InterruptedException when the run was stopped
     */
    public static Contents write(Graph graph, Discovery.Site site, long pass, Named drives, Named lists, Held held)
            throws InterruptedException {
        WalkContext context = graph.context();
        String part = Parts.site(site.id());
        JsonNode state = context.state().part(part).map(Graph::json).orElse(null);
        Set<String> beforeDrives = held.drives(site.id());
        Set<String> beforeLists = held.lists(site.id());
        if (state != null && state.path("pass").asLong() == pass) {
            return new Contents(List.copyOf(beforeDrives), List.copyOf(beforeLists));
        }
        // what Graph lists, also what the text no longer reads when the state has any: so a record tells gone apart
        // from unread
        Found foundDrives = foundDrives(graph, site.id(), drives, !beforeDrives.isEmpty());
        Found foundLists = foundLists(graph, site.id(), lists, !beforeLists.isEmpty());
        String hash = Graph.hash(site.json());
        Commits commits = new Commits(context);
        if (state == null || !hash.equals(state.path("hash").asText())) {
            StreamSlot siteRecord = context.expect(Parts.site(site.id()) + ":" + hash);
            siteRecord.entry("site", Graph.bytes(site.json()), site.from());
            siteRecord.done();
        }
        records(context, commits, foundDrives.listed(), site.id(), DRIVE, Parts::drive);
        records(context, commits, foundLists.listed(), site.id(), "list", id -> Parts.list(site.id(), id));
        leftBehind(context, commits, beforeDrives, foundDrives, pass, DRIVE, Parts::drive);
        leftBehind(context, commits, beforeLists, foundLists, pass, "list", id -> Parts.list(site.id(), id));
        commits.put(part, Graph.object().put("pass", pass).put("hash", hash).toString());
        commits.flush();
        return new Contents(List.copyOf(foundDrives.listed().keySet()), List.copyOf(foundLists.listed().keySet()));
    }

    // what Graph lists of a kind, by id: those the text reads, and the ids of all, which tell a part gone from unread
    private record Found(TreeMap<String, Graph.Listed> listed, Set<String> inGraph) {
    }

    // the drives of a site: asked for when the text reads some or the state has some
    private static Found foundDrives(Graph graph, String siteId, Named drives, boolean had)
            throws InterruptedException {
        TreeMap<String, Graph.Listed> listed = new TreeMap<>();
        Set<String> inGraph = new TreeSet<>();
        if (!drives.none() || had) {
            for (Graph.Listed drive : graph.list("/sites/" + siteId + "/drives", "the drives of a site")) {
                String id = drive.resource().path("id").asText();
                inGraph.add(id);
                if (drives.wants(drive.resource().path("name").asText())) {
                    listed.put(id, drive);
                }
            }
        }
        return new Found(listed, inGraph);
    }

    // the lists of a site, but the libraries, which are drives: asked for when the text reads some or the state has
    // some
    private static Found foundLists(Graph graph, String siteId, Named lists, boolean had)
            throws InterruptedException {
        TreeMap<String, Graph.Listed> listed = new TreeMap<>();
        Set<String> inGraph = new TreeSet<>();
        if (!lists.none() || had) {
            for (Graph.Listed list : graph.list("/sites/" + siteId + "/lists", "the lists of a site")) {
                JsonNode resource = list.resource();
                if (!NOT_LISTS.contains(resource.path("list").path("template").asText())) {
                    inGraph.add(resource.path("id").asText());
                    if (lists.wants(Graph.text(resource, "displayName"), Graph.text(resource, "name"))) {
                        listed.put(resource.path("id").asText(), list);
                    }
                }
            }
        }
        return new Found(listed, inGraph);
    }

    // the parts of a kind the state had and the pass no longer reads: the record of each, and its removal
    private static void leftBehind(WalkContext context, Commits commits, Set<String> before, Found found, long pass,
                                   String kind, UnaryOperator<String> part) {
        for (String id : before) {
            if (!found.listed().containsKey(id)) {
                commits.remove(left(context, part.apply(id), pass, kind, id, found.inGraph().contains(id)));
                dropSweep(context, commits, kind, id);
            }
        }
    }

    /**
     * Removes the part of a drive's permissions sweep, which a run stopped in the sweep left, when the drive is no
     * longer read: its items are not asked for again.
     *
     * @param context the walk's context
     * @param commits the commits of the step
     * @param kind    {@code site}, {@code drive} or {@code list}
     * @param id      the id
     */
    public static void dropSweep(WalkContext context, Commits commits, String kind, String id) {
        if (kind.equals(DRIVE) && context.state().part(Parts.sweep(id)).isPresent()) {
            commits.remove(Parts.sweep(id));
        }
    }

    // the record of each drive or list whose JSON changed, with the part that keeps its hash and its site
    private static void records(WalkContext context, Commits commits, Map<String, Graph.Listed> listed,
                                String siteId, String kind, UnaryOperator<String> part) {
        for (Map.Entry<String, Graph.Listed> each : listed.entrySet()) {
            String key = part.apply(each.getKey());
            Optional<String> kept = context.state().part(key);
            String hash = Graph.hash(each.getValue().resource());
            if (!hash.equals(DeltaPart.hashOf(kept))) {
                StreamSlot written = context.expect(key + ":" + hash);
                written.entry(kind, Graph.bytes(each.getValue().resource()), each.getValue().from());
                written.done();
                commits.put(key, DeltaPart.described(kept, hash, siteId));
            }
        }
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
        ObjectNode noted = Graph.object();
        noted.put(kind, id);
        slot.record(exists ? "unread" : "gone", Graph.bytes(noted));
        slot.done();
        return part;
    }
}
