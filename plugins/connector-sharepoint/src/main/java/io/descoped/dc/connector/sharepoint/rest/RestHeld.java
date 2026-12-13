package io.descoped.dc.connector.sharepoint.rest;

import io.descoped.dc.api.connector.WalkState;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The parts of role assignments the state has, by site and list, found once when a run begins: a site's part, each
 * list's part, the scan of its items and the buckets of their hashes. A pass takes from it what a site or list left
 * behind (a list the text no longer reads, or a level lowered), so no pass looks through all of the state's parts for
 * each site.
 */
public final class RestHeld {

    // the parts of one list
    static final class ListParts {
        boolean list;
        boolean scan;
        final TreeSet<Long> buckets = new TreeSet<>();
    }

    private final Set<String> sites = new TreeSet<>();
    private final Map<String, TreeMap<String, ListParts>> lists = new HashMap<>();

    private RestHeld() {
    }

    /**
     * Reads the parts of role assignments the state has.
     *
     * @param state the walk's state
     * @return the index
     */
    public static RestHeld of(WalkState state) {
        RestHeld held = new RestHeld();
        for (String key : state.parts()) {
            if (key.startsWith(Parts.REST_SITE)) {
                held.sites.add(key.substring(Parts.REST_SITE.length()));
            } else if (key.startsWith(Parts.REST_LIST)) {
                held.parts(key.substring(Parts.REST_LIST.length())).list = true;
            } else if (key.startsWith(Parts.REST_SCAN)) {
                held.parts(key.substring(Parts.REST_SCAN.length())).scan = true;
            } else if (key.startsWith(Parts.REST_ITEMS)) {
                String rest = key.substring(Parts.REST_ITEMS.length());
                int slash = rest.lastIndexOf('/');
                if (slash > 0) {
                    try {
                        held.parts(rest.substring(0, slash)).buckets.add(Long.parseLong(rest.substring(slash + 1)));
                    } catch (NumberFormatException _) {
                        // not a bucket of ours
                    }
                }
            }
        }
        return held;
    }

    // the parts of a list, by its key: the site's id, a slash and the list's id
    private ListParts parts(String siteAndList) {
        int slash = siteAndList.indexOf('/');
        String site = slash < 0 ? siteAndList : siteAndList.substring(0, slash);
        String list = slash < 0 ? "" : siteAndList.substring(slash + 1);
        return lists.computeIfAbsent(site, _ -> new TreeMap<>()).computeIfAbsent(list, _ -> new ListParts());
    }

    /**
     * Whether the state has no part of role assignments.
     *
     * @return whether it has none
     */
    public boolean isEmpty() {
        return sites.isEmpty() && lists.isEmpty();
    }

    /**
     * The sites whose parts the state has.
     *
     * @return their ids, sorted
     */
    public Set<String> sites() {
        TreeSet<String> all = new TreeSet<>(sites);
        all.addAll(lists.keySet());
        return all;
    }

    /**
     * The ids of the lists of a site the state has parts of.
     *
     * @param siteId the site
     * @return their ids, sorted
     */
    public Set<String> lists(String siteId) {
        TreeMap<String, ListParts> of = lists.get(siteId);
        return of == null ? Set.of() : new TreeSet<>(of.keySet());
    }

    /**
     * Whether the state has a part of a site's own role assignments.
     *
     * @param siteId the site
     * @return whether it has
     */
    public boolean hasSite(String siteId) {
        return sites.contains(siteId);
    }

    ListParts list(String siteId, String listId) {
        TreeMap<String, ListParts> of = lists.get(siteId);
        ListParts parts = of == null ? null : of.get(listId);
        return parts == null ? new ListParts() : parts;
    }
}
