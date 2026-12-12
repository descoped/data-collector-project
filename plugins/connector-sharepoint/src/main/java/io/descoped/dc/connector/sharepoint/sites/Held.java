package io.descoped.dc.connector.sharepoint.sites;

import io.descoped.dc.api.connector.WalkState;
import io.descoped.dc.connector.sharepoint.graph.DeltaPart;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The drives and lists the state has, by their site, found once when a run begins: the part of each drive and list
 * says which site it is of ({@link DeltaPart#siteOf}), so the site's part holds no list of them and a site of any
 * number of drives and lists stays within the size dc allows a part. The index is of what was committed when the run
 * began; a site's own parts change only when the walk comes to the site.
 */
public final class Held {

    private final Map<String, Set<String>> drives = new HashMap<>();
    private final Map<String, Set<String>> lists = new HashMap<>();

    private Held() {
    }

    /**
     * Reads the parts of the drives and the lists the state has.
     *
     * @param state the walk's state
     * @return the index
     */
    public static Held of(WalkState state) {
        Held held = new Held();
        for (String key : state.parts()) {
            if (key.startsWith(Parts.DRIVE)) {
                String site = siteOf(state, key);
                if (site != null) {
                    held.drives.computeIfAbsent(site, _ -> new TreeSet<>()).add(key.substring(Parts.DRIVE.length()));
                }
            } else if (key.startsWith(Parts.LIST)) {
                // the word list, a colon, the site's id, a slash and the list's id
                String site = siteOf(state, key);
                // a part whose key and site disagree is none of a site's
                if (site != null && key.startsWith(Parts.LIST + site + "/")) {
                    held.lists.computeIfAbsent(site, _ -> new TreeSet<>())
                            .add(key.substring(Parts.LIST.length() + site.length() + 1));
                }
            }
        }
        return held;
    }

    private static String siteOf(WalkState state, String key) {
        return state.part(key).map(Graph::json).map(DeltaPart::siteOf).orElse(null);
    }

    /**
     * The ids of the drives of a site the state has.
     *
     * @param siteId the site
     * @return the ids, sorted
     */
    public Set<String> drives(String siteId) {
        return drives.getOrDefault(siteId, Set.of());
    }

    /**
     * The ids of the lists of a site the state has.
     *
     * @param siteId the site
     * @return the ids, sorted
     */
    public Set<String> lists(String siteId) {
        return lists.getOrDefault(siteId, Set.of());
    }
}
