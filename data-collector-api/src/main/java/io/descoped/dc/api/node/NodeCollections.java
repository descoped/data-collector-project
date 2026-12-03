package io.descoped.dc.api.node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// the copies a node record keeps of the collections it is given: unmodifiable, in the given order, with a null element
// or value kept; a null collection stays null
final class NodeCollections {

    private NodeCollections() {
    }

    static <T> List<T> list(List<T> list) {
        return list == null ? null : Collections.unmodifiableList(new ArrayList<>(list));
    }

    static <K, V> Map<K, V> map(Map<K, V> map) {
        return map == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    // a map of lists: the map and each list copied
    static <K, V> Map<K, List<V>> mapOfLists(Map<K, ? extends List<V>> map) {
        if (map == null) {
            return null;
        }
        Map<K, List<V>> copy = new LinkedHashMap<>();
        map.forEach((key, values) -> copy.put(key, list(values)));
        return Collections.unmodifiableMap(copy);
    }
}
