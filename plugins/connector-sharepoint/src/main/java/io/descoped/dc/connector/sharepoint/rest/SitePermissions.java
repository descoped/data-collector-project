package io.descoped.dc.connector.sharepoint.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.connector.sharepoint.graph.Commits;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;
import io.descoped.dc.connector.sharepoint.sites.Discovery;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Who has access to a site, its lists and their items, with {@code site-permissions}: their role assignments, as
 * SharePoint's REST API gives them ({@link Roles}), which Microsoft Graph v1.0 does not. A pass reads them after a
 * site's pages, with the login the text names, to the host of the site's {@code webUrl}.
 * <ul>
 * <li>{@code sites}: the site's own, at {@code site:{siteId}/permissions:{hash}}, when the site has role assignments
 * of its own ({@code HasUniqueRoleAssignments}; a site that inherits its parent's, a subsite, has no document).</li>
 * <li>{@code lists}: also each list the text reads ({@code lists}; a document library is a drive, whose files
 * {@code permissions} covers through Graph), at {@code list:{siteId}/{listId}/permissions:{hash}}, when the list has
 * its own.</li>
 * <li>{@code items}: also each item of those lists that has its own, at
 * {@code listitem:{siteId}/{listId}/{itemId}/permissions:{hash}} ({@link ListItems}).</li>
 * </ul>
 * The {@code hash} is that of the document the position holds, so a position is written once in a pass and what
 * changed has another. Across passes a document may come back to an earlier position (A, then B, then A again; or after
 * a level is lowered and raised), so the latest message of a position in the stream is the current one. A record that
 * the role assignments are gone is at {@code .../permissions:gone:{pass}}.
 * No REST API has a delta of role assignments, so each pass asks again for the site's and each list's, and for the list
 * items it enumerates a list's items with {@code Id} and {@code HasUniqueRoleAssignments}, and reads the role
 * assignments of those that have their own. What the pass stores of each is held to the hash the state has of what the
 * pass before stored: a document is written only when its hash differs, and a record {@code permissions-gone} when the
 * thing is gone, or no longer has role assignments of its own (it inherits again), or a list item is no longer there.
 * <p>
 * A personal site (OneDrive), whose host is {@code {tenant}-my.sharepoint.com}, gets a record
 * {@code permissions-skipped} instead: its token's resource is another host than the tenant's, so one login cannot
 * ask both. A level lowered, or a text that no longer asks, drops what the state kept of it, with no record; raised
 * again, it stores every document anew.
 */
public final class SitePermissions {

    /**
     * The key of a document of role assignments.
     */
    static final String KEY = "permissions";

    // a position that holds a document of role assignments, by the thing's base: the word site, list or listitem, a
    // colon, and the ids of the site, the list and the item it is, joined by slashes
    static String document(String base, String hash) {
        return base + "/" + KEY + ":" + hash;
    }

    // the position of the record that a thing's role assignments are gone in a pass
    static String goneAt(String base, long pass) {
        return base + "/" + KEY + ":gone:" + pass;
    }

    /**
     * The record where the role assignments are gone, or are the parent's again.
     */
    static final String GONE = "permissions-gone";

    /**
     * The record of a site whose role assignments the connector does not read.
     */
    static final String SKIPPED = "permissions-skipped";

    private static final byte[] EMPTY = "{}".getBytes(StandardCharsets.UTF_8);
    // the pass whose scan of a list's items ended, in the list's part
    private static final String ITEMS_PASS = "items";

    /**
     * What the text asks for.
     */
    public enum Level {
        /**
         * No role assignment is read.
         */
        NONE,
        /**
         * The role assignments of each site.
         */
        SITES,
        /**
         * Also those of each list the text reads.
         */
        LISTS,
        /**
         * Also those of each list item that has its own.
         */
        ITEMS;

        boolean atLeast(Level other) {
            return compareTo(other) >= 0;
        }
    }

    /**
     * What the text asks for: the level, and the login that asks SharePoint's REST API.
     *
     * @param level the level
     * @param login the name of the login, {@code null} for {@link Level#NONE}
     * @param keepUrls whether the groups of sharing links are stored as they are ({@code links keep-urls})
     */
    public record Wanted(Level level, String login, boolean keepUrls) {

        /**
         * Nothing.
         */
        public static final Wanted NONE = new Wanted(Level.NONE, null, false);
    }

    private SitePermissions() {
    }

    /**
     * What a text that asks for no role assignments leaves behind: the parts of an earlier text that did, dropped with
     * no record, in commits of a bounded size.
     *
     * @param context the walk's context
     * @param held    the parts the state has
     */
    public static void dropAll(WalkContext context, RestHeld held) {
        if (held.isEmpty()) {
            return;
        }
        Commits commits = new Commits(context);
        for (String site : held.sites()) {
            if (held.hasSite(site)) {
                commits.remove(Parts.restSite(site));
            }
            for (String list : held.lists(site)) {
                dropList(context, commits, held, site, list, true, false, 0);
            }
        }
        commits.flush();
    }

    /**
     * Reads a site's role assignments, and those of its lists and items as far as the level goes, in this pass.
     *
     * @param graph  Graph
     * @param wanted what the text asks for
     * @param held   the parts the state had when the run began
     * @param site   the site
     * @param lists  the ids of the lists the pass reads, sorted
     * @param pass   the pass
     * @throws InterruptedException when the run was stopped
     */
    public static void walk(Graph graph, Wanted wanted, RestHeld held, Discovery.Site site, List<String> lists,
                            long pass) throws InterruptedException {
        WalkContext context = graph.context();
        Rest rest = new Rest(graph, wanted.login());
        String web = webUrl(site);
        if (web == null || personal(web)) {
            skipped(context, site, pass);
            return;
        }
        Level level = wanted.level();
        stale(context, held, site.id(), Set.copyOf(lists), level, pass);
        siteLevel(rest, context, site, web, wanted.keepUrls(), pass);
        if (level.atLeast(Level.LISTS)) {
            for (String list : lists) {
                listLevel(rest, context, held, site, web, list, level.atLeast(Level.ITEMS), wanted.keepUrls(), pass);
            }
        }
    }

    /**
     * What a site that is gone leaves behind: a record {@code permissions-gone} at the site's gone position and at each
     * list's when the state had documents of them, and every part of the site's role assignments removed.
     *
     * @param context the walk's context
     * @param commits the commits of the step
     * @param held    the parts the state had when the run began
     * @param siteId  the site
     * @param level   what the text asks for now: with {@link Level#NONE} no record tells that they are gone
     * @param pass    the pass
     */
    public static void leaving(WalkContext context, Commits commits, RestHeld held, String siteId, Level level,
                               long pass) {
        if (level != Level.NONE && state(context, Parts.restSite(siteId)).has("hash")) {
            gone(context, goneAt(Parts.site(siteId), pass));
        }
        if (held.hasSite(siteId)) {
            commits.remove(Parts.restSite(siteId));
        }
        for (String list : held.lists(siteId)) {
            if (level.atLeast(Level.LISTS) && state(context, Parts.restList(siteId, list)).has("hash")) {
                gone(context, goneAt(Parts.list(siteId, list), pass));
            }
            dropList(context, commits, held, siteId, list, true, level.atLeast(Level.ITEMS), pass);
        }
    }

    // what the state has of a site's lists that this pass does not read: the lists the text no longer reads or that
    // are gone, with a record when it asks for lists; and the scans and the hashes of the items, when it asks for none
    private static void stale(WalkContext context, RestHeld held, String siteId, Set<String> reading, Level level,
                              long pass) {
        Commits commits = new Commits(context);
        for (String list : held.lists(siteId)) {
            boolean readNow = level.atLeast(Level.LISTS) && reading.contains(list);
            if (!readNow) {
                if (level.atLeast(Level.LISTS) && state(context, Parts.restList(siteId, list)).has("hash")) {
                    gone(context, goneAt(Parts.list(siteId, list), pass));
                }
                dropList(context, commits, held, siteId, list, true, level.atLeast(Level.ITEMS), pass);
            } else if (!level.atLeast(Level.ITEMS)) {
                dropList(context, commits, held, siteId, list, false, false, pass);
            }
        }
        commits.flush();
    }

    // the parts of a list the state has: its own when asked, and its items' scan and buckets, each item with a record
    // that its role assignments are gone when asked
    private static void dropList(WalkContext context, Commits commits, RestHeld held, String siteId, String list,
                                 boolean own, boolean recordItems, long pass) {
        RestHeld.ListParts parts = held.list(siteId, list);
        if (own && parts.list) {
            commits.remove(Parts.restList(siteId, list));
        }
        if (parts.scan) {
            commits.remove(Parts.restScan(siteId, list));
        }
        for (long bucket : parts.buckets) {
            String key = Parts.restItems(siteId, list, bucket);
            if (recordItems) {
                ListItems.goneIn(context, siteId, list, state(context, key), pass);
            }
            commits.remove(key);
            if (recordItems) {
                // a bucket's records in a commit with its removal: dc takes at most 10,000 places in a batch
                commits.flush();
            }
        }
    }

    // a site's own role assignments, when this pass has not read them
    private static void siteLevel(Rest rest, WalkContext context, Discovery.Site site, String web,
                                  boolean keepUrls, long pass)
            throws InterruptedException {
        String part = Parts.restSite(site.id());
        ObjectNode state = state(context, part);
        if (state.path("pass").asLong() == pass) {
            return;
        }
        String at = web + "/_api/web";
        Roles.Read read = Roles.unique(rest, at) == Roles.Own.YES ? Roles.assignments(rest, at, keepUrls) : null;
        settle(context, part, state, read, Parts.site(site.id()), pass);
    }

    // a list's own role assignments, when this pass has not read them, and its items' as far as the level goes
    private static void listLevel(Rest rest, WalkContext context, RestHeld held, Discovery.Site site, String web,
                                  String listId, boolean items, boolean keepUrls, long pass)
            throws InterruptedException {
        String part = Parts.restList(site.id(), listId);
        ObjectNode state = state(context, part);
        String at = web + "/_api/web/lists(guid'" + listId + "')";
        if (state.path("gone").asLong() == pass) {
            // a run stopped while it dealt with a list that is gone: what is left of it is dealt with
            listGone(context, site.id(), listId, held.list(site.id(), listId).buckets, items, state, part, pass);
            return;
        }
        if (state.path("pass").asLong() != pass) {
            Roles.Own unique = Roles.unique(rest, at);
            if (unique == Roles.Own.GONE) {
                listGone(context, site.id(), listId, held.list(site.id(), listId).buckets, items, state, part, pass);
                return;
            }
            Roles.Read read = unique == Roles.Own.YES ? Roles.assignments(rest, at, keepUrls) : null;
            state = settle(context, part, state, read, Parts.list(site.id(), listId), pass);
        }
        if (items && state.path(ITEMS_PASS).asLong() != pass) {
            Optional<Set<Long>> buckets = ListItems.scan(rest, context, held.list(site.id(), listId), site.id(), listId,
                    at, keepUrls, pass);
            if (buckets.isPresent()) {
                // the list was deleted during the scan
                listGone(context, site.id(), listId, buckets.get(), true, state, part, pass);
                return;
            }
            state.put(ITEMS_PASS, pass);
            context.commit(PartChanges.none().put(part, state.toString()));
        }
    }

    // a list that Graph lists and the service says is not there (404, when its role assignments or its items are asked
    // for): in this pass, the record that its role assignments are gone, a record for each of its items that had role
    // assignments of their own, and its parts removed. The list's part says in the first commit that the list is gone in
    // this pass (without its hash), with the first of the removals, so that a run that goes on after a stop at any place
    // of it ends the same work, and writes what a run nothing stopped writes
    private static void listGone(WalkContext context, String siteId, String listId, Set<Long> buckets, boolean items,
                                 ObjectNode state, String part, long pass) {
        if (Graph.text(state, "hash") != null) {
            gone(context, goneAt(Parts.list(siteId, listId), pass));
        }
        ObjectNode marked = state.deepCopy();
        marked.remove("hash");
        marked.put("pass", pass).put(ITEMS_PASS, pass).put("gone", pass);
        Commits commits = new Commits(context);
        commits.put(part, marked.toString());
        if (items) {
            for (long bucket : buckets) {
                String key = Parts.restItems(siteId, listId, bucket);
                ListItems.goneIn(context, siteId, listId, state(context, key), pass);
                commits.remove(key);
                // a bucket's records in a commit with its removal: dc takes at most 10,000 places in a batch
                commits.flush();
            }
            String scan = Parts.restScan(siteId, listId);
            if (context.state().part(scan).isPresent()) {
                commits.remove(scan);
            }
        }
        commits.flush();
    }

    // what a read gives of a thing's role assignments, held to the hash the state has of the last: the document when
    // it changed, a record when the thing is gone or has none of its own, nothing when it is the same; the part's state
    // after, committed with it
    private static ObjectNode settle(WalkContext context, String part, ObjectNode state, Roles.Read read,
                                     String base, long pass) {
        String before = Graph.text(state, "hash");
        ObjectNode now = state.deepCopy();
        now.put("pass", pass);
        if (read == null) {
            if (before != null) {
                gone(context, goneAt(base, pass));
                now.remove("hash");
            }
        } else {
            String hash = Roles.hash(read.document());
            if (!hash.equals(before)) {
                StreamSlot slot = context.expect(document(base, hash));
                if (!slot.repeated()) {
                    slot.entry(KEY, Graph.bytes(read.document()), read.from());
                }
                slot.done();
                now.put("hash", hash);
            }
        }
        context.commit(PartChanges.none().put(part, now.toString()));
        return now;
    }

    // the record that a thing's role assignments are gone, at a position
    static void gone(WalkContext context, String position) {
        StreamSlot slot = context.expect(position);
        slot.record(GONE, EMPTY);
        slot.done();
    }

    // a personal site: a record once, kept in the site's part
    private static void skipped(WalkContext context, Discovery.Site site, long pass) {
        String part = Parts.restSite(site.id());
        ObjectNode state = state(context, part);
        if (state.has("skipped")) {
            return;
        }
        String web = webUrl(site);
        ObjectNode noted = Graph.object().put("reason", web == null ? "no-web-url" : "personal-site");
        StreamSlot slot = context.expect(Parts.site(site.id()) + "/" + KEY + ":skipped");
        slot.record(SKIPPED, Graph.bytes(noted));
        slot.done();
        context.commit(PartChanges.none().put(part, Graph.object().put("pass", pass).put("skipped", true).toString()));
    }

    static ObjectNode state(WalkContext context, String part) {
        JsonNode json = context.state().part(part).map(Graph::json).orElse(null);
        return json instanceof ObjectNode object ? object.deepCopy() : Graph.object();
    }

    // the site's address, without the slashes that end it
    private static String webUrl(Discovery.Site site) {
        String url = Graph.text(site.json(), "webUrl");
        if (url == null) {
            return null;
        }
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    // whether a site is a personal one: the first label of its host ends with -my, as in contoso-my.sharepoint.com
    private static boolean personal(String webUrl) {
        try {
            String host = new URI(webUrl).getHost();
            return host != null && host.toLowerCase(Locale.ROOT).split("\\.", 2)[0].endsWith("-my");
        } catch (URISyntaxException _) {
            return true;
        }
    }
}
