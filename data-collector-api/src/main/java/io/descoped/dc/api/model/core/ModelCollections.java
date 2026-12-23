package io.descoped.dc.api.model.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// the checks and the copies the model records share: a copy is unmodifiable and keeps the order it was given in
public final class ModelCollections {

    private ModelCollections() {
    }

    /** A name or an id: not null and not blank. */
    public static String name(String name, String what) {
        Objects.requireNonNull(name, what);
        if (name.isBlank()) {
            throw new IllegalArgumentException(what + " is blank");
        }
        return name;
    }

    /** A name that may be left out: null, or not blank. */
    public static String optionalName(String name, String what) {
        return name == null ? null : name(name, what);
    }

    /** A list without a null element. */
    public static <T> List<T> list(List<T> list, String what) {
        Objects.requireNonNull(list, what);
        List<T> copy = new ArrayList<>(list.size());
        for (T element : list) {
            copy.add(Objects.requireNonNull(element, () -> what + " contains null"));
        }
        return Collections.unmodifiableList(copy);
    }

    /** A list of names, none of them blank. */
    public static List<String> names(List<String> names, String what) {
        List<String> copy = list(names, what);
        copy.forEach(name -> name(name, what));
        return copy;
    }

    /** A list of names, none of them blank and none twice. */
    public static List<String> uniqueNames(List<String> names, String what) {
        List<String> copy = names(names, what);
        if (new java.util.HashSet<>(copy).size() != copy.size()) {
            throw new IllegalArgumentException(what + " contains a name twice");
        }
        return copy;
    }

    /** A map from names to values, without a null value. */
    public static <V> Map<String, V> map(Map<String, V> map, String what) {
        Map<String, V> copy = mapWithNulls(map, what);
        copy.values().forEach(value -> Objects.requireNonNull(value, () -> what + " contains null"));
        return copy;
    }

    /** A map from names to values, where a value may be null. */
    public static <V> Map<String, V> mapWithNulls(Map<String, V> map, String what) {
        Objects.requireNonNull(map, what);
        Map<String, V> copy = new LinkedHashMap<>();
        map.forEach((key, value) -> copy.put(name(key, what), value));
        return Collections.unmodifiableMap(copy);
    }

    /** A map from names to lists: the map and each list copied, without a null or empty list and without a null element. */
    public static <V> Map<String, List<V>> mapOfLists(Map<String, ? extends List<V>> map, String what) {
        Objects.requireNonNull(map, what);
        Map<String, List<V>> copy = new LinkedHashMap<>();
        map.forEach((key, values) -> {
            List<V> list = list(values, what);
            if (list.isEmpty()) {
                throw new IllegalArgumentException(what + " has a name without a value");
            }
            copy.put(name(key, what), list);
        });
        return Collections.unmodifiableMap(copy);
    }
}
