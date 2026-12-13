package io.descoped.dc.connector.sharepoint.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Commits;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The role assignments of a list's items, with {@code site-permissions items}: the items of a list are enumerated with
 * {@code ?$select=Id,HasUniqueRoleAssignments&$top=...}, page by page, and for each that has role assignments of its
 * own ({@link Roles#assignments}, at once for the page's items) the document is written at
 * {@code listitem:{siteId}/{listId}/{itemId}/permissions:{hash}} when its hash differs from what the state has.
 * <ul>
 * <li>The state of the scan is its part ({@code rest-scan:{siteId}/{listId}}): the pass, the link of the next page and
 * whether the scan ended. Each page is a batch, committed with the link, so a run stopped goes on at the page it stopped
 * in.</li>
 * <li>The hashes are kept in buckets of a thousand item ids ({@code rest-items:{siteId}/{listId}/{bucket}}), each
 * {@code {id: "hash:pass"}} for the items with role assignments of their own, at most a thousand entries and some
 * 40 KB, within the 64 KiB dc allows a part, so a list of any number of items works. The pass of an entry is the
 * last pass that saw the item with role assignments of its own.</li>
 * <li>When the scan has ended, each entry the pass did not see is gone, or has no role assignments of its own now: a
 * record {@code permissions-gone} at its position, and the entry removed.</li>
 * </ul>
 */
final class ListItems {

    // the most items a page asks for
    private static final int PAGE = 500;
    // the ids a bucket holds
    private static final long BUCKET = 1000;

    private ListItems() {
    }

    // the base of the positions of a list item's role assignments
    private static String itemBase(String siteId, String listId, String id) {
        return "listitem:" + siteId + "/" + listId + "/" + id;
    }

    /**
     * The records that the role assignments of the items a bucket holds are gone, for a list that is gone or that the
     * text no longer reads, in the order of the items' ids.
     *
     * @param context the walk's context
     * @param siteId  the site
     * @param listId  the list
     * @param bucket  the bucket's state: {@code {id: "hash:pass"}}
     * @param pass    the pass
     */
    static void goneIn(WalkContext context, String siteId, String listId, ObjectNode bucket, long pass) {
        List<Long> ids = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : bucket.properties()) {
            ids.add(Long.parseLong(entry.getKey()));
        }
        ids.sort(null);
        for (long id : ids) {
            SitePermissions.gone(context, SitePermissions.goneAt(itemBase(siteId, listId, String.valueOf(id)), pass));
        }
    }

    // the page of the items the pass asks for first, and the hashes the pass changes
    private static final class Scan {
        final Rest rest;
        final WalkContext context;
        final String siteId;
        final String listId;
        final long pass;
        final String at;
        final boolean keepUrls;
        final TreeSet<Long> held;
        final Map<Long, ObjectNode> buckets = new HashMap<>();
        // the buckets the page being read changed
        final Set<Long> touched = new HashSet<>();

        Scan(Rest rest, WalkContext context, String siteId, String listId, String at, boolean keepUrls, long pass,
             TreeSet<Long> held) {
            this.rest = rest;
            this.context = context;
            this.siteId = siteId;
            this.listId = listId;
            this.at = at;
            this.keepUrls = keepUrls;
            this.pass = pass;
            this.held = held;
        }

        // an item's own address
        String itemUrl(long id) {
            return at + "/items(" + id + ")";
        }

        // the bucket of an id, as the state has it
        ObjectNode bucket(long id) {
            return bucketAt(id / BUCKET);
        }

        ObjectNode bucketAt(long bucket) {
            return buckets.computeIfAbsent(bucket,
                    number -> SitePermissions.state(context, Parts.restItems(siteId, listId, number)));
        }

        String base(String id) {
            return itemBase(siteId, listId, id);
        }
    }

    /**
     * Scans a list's items for role assignments in a pass, and writes what changed.
     *
     * @param rest   the REST API
     * @param context the walk's context
     * @param held   the parts of the list the state had when the run began
     * @param siteId the site
     * @param listId the list
     * @param at     the list's URL: {@code {site}/_api/web/lists(guid'{id}')}
     * @param keepUrls whether the groups of sharing links are stored as they are
     * @param pass   the pass
     * @return nothing when the scan ended; when the service says the list is not there ({@code 404}, also partway
     *         through), the numbers of the buckets the state has of its items, which the caller deals with
     * @throws InterruptedException when the run was stopped
     */
    static Optional<Set<Long>> scan(Rest rest, WalkContext context, RestHeld.ListParts held, String siteId,
                                    String listId, String at, boolean keepUrls, long pass) throws InterruptedException {
        Scan scan = new Scan(rest, context, siteId, listId, at, keepUrls, pass, new TreeSet<>(held.buckets));
        String part = Parts.restScan(siteId, listId);
        ObjectNode state = SitePermissions.state(context, part);
        boolean here = state.path("pass").asLong() == pass;
        if (!(here && state.path("done").asBoolean())) {
            String start = at + "/items?$select=Id,HasUniqueRoleAssignments&$top=" + PAGE;
            boolean resumed = here && state.hasNonNull("link");
            if (!enumerate(scan, part, resumed ? state.get("link").asText() : start, resumed ? start : null)) {
                return Optional.of(scan.held);
            }
        }
        goneItems(scan);
        return Optional.empty();
    }

    // the pages of the items, each a batch
    // a link the state kept that the service refuses, which it may after a stop, starts the scan again at its start
    // false when the service says the list is not there
    private static boolean enumerate(Scan scan, String part, String first, String again) throws InterruptedException {
        String url = first;
        String start = again;
        while (url != null) {
            Answer page = scan.rest.get(url);
            if (start != null && page.status() != 200) {
                url = start;
                start = null;
                continue;
            }
            start = null;
            if (page.status() == 404) {
                return false;
            }
            if (page.status() != 200) {
                throw Rest.failed(Codes.REFUSED, "the items of a list", page);
            }
            JsonNode json = Rest.json(page);
            String next = Rest.next(json);
            read(scan, json);
            Commits commits = new Commits(scan.context);
            for (Map.Entry<Long, ObjectNode> bucket : scan.buckets.entrySet()) {
                // only the buckets this page changed are put: those it did not touch are as the state has them
                if (!scan.touched.contains(bucket.getKey())) {
                    continue;
                }
                commits.put(Parts.restItems(scan.siteId, scan.listId, bucket.getKey()), bucket.getValue().toString());
            }
            scan.touched.clear();
            commits.put(part, next == null ? ended(scan.pass)
                    : Graph.object().put("pass", scan.pass).put("link", next).toString());
            commits.flush();
            url = next;
        }
        return true;
    }

    private static String ended(long pass) {
        return Graph.object().put("pass", pass).put("done", true).toString();
    }

    // a page of items: the role assignments of each that has its own, read at once, then each document that changed
    private static void read(Scan scan, JsonNode json) throws InterruptedException {
        List<Long> unique = new ArrayList<>();
        for (JsonNode item : json.path("value")) {
            long id = item.path("Id").asLong(-1);
            if (id >= 0 && item.path("HasUniqueRoleAssignments").asBoolean(false)) {
                unique.add(id);
            }
        }
        Map<Long, Optional<Roles.Read>> reads = new ConcurrentHashMap<>();
        try (WalkTasks tasks = scan.context.tasks()) {
            for (long id : unique) {
                tasks.fork(() -> reads.put(id, Optional.ofNullable(Roles.assignments(scan.rest,
                        scan.itemUrl(id), scan.keepUrls))));
            }
            tasks.join();
        }
        for (long id : unique) {
            Roles.Read read = reads.get(id).orElse(null);
            if (read == null) {
                // the item is gone since it was listed: the pass does not see it, and the end of the scan says so
                continue;
            }
            ObjectNode bucket = scan.bucket(id);
            String key = String.valueOf(id);
            String hash = Roles.hash(read.document());
            String before = bucket.hasNonNull(key) ? bucket.get(key).asText().split(":", 2)[0] : null;
            if (!hash.equals(before)) {
                StreamSlot slot = scan.context.expect(SitePermissions.document(scan.base(key), hash));
                if (!slot.repeated()) {
                    slot.entry(SitePermissions.KEY, Graph.bytes(read.document()), read.from());
                }
                slot.done();
            }
            bucket.put(key, hash + ":" + scan.pass);
            scan.touched.add(id / BUCKET);
            scan.held.add(id / BUCKET);
        }
    }

    // when the scan has ended: each entry the pass did not see is gone, or has no role assignments of its own now
    private static void goneItems(Scan scan) {
        Commits commits = new Commits(scan.context);
        for (long number : new ArrayList<>(scan.held)) {
            ObjectNode bucket = scan.bucketAt(number);
            List<Long> gone = new ArrayList<>();
            for (Map.Entry<String, JsonNode> entry : bucket.properties()) {
                String[] stamped = entry.getValue().asText().split(":", 2);
                if (stamped.length < 2 || Long.parseLong(stamped[1]) != scan.pass) {
                    gone.add(Long.parseLong(entry.getKey()));
                }
            }
            gone.sort(null);
            for (long id : gone) {
                SitePermissions.gone(scan.context, SitePermissions.goneAt(scan.base(String.valueOf(id)),
                        scan.pass));
                bucket.remove(String.valueOf(id));
            }
            String key = Parts.restItems(scan.siteId, scan.listId, number);
            if (bucket.isEmpty()) {
                if (scan.context.state().part(key).isPresent()) {
                    commits.remove(key);
                }
                scan.held.remove(number);
            } else if (!gone.isEmpty()) {
                commits.put(key, bucket.toString());
            }
            if (!gone.isEmpty()) {
                // a bucket's records, up to a thousand, in a commit with its change: dc takes at most 10,000 places
                // in a batch
                commits.flush();
            }
        }
        commits.flush();
    }
}
