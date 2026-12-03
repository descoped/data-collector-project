package io.descoped.dc.application.controller;

import io.descoped.dc.api.http.Request;
import org.junit.jupiter.api.Test;

import java.util.NavigableMap;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class PathPredicateAndTreeMapTest {

    @Test
    void thatUniqueEntriesAreAddedToTreeMap() {
        PathPredicate key0 = PathPredicate.of(0, "/foo", Request.Method.GET);
        PathPredicate key1 = PathPredicate.of(1, "/foo/{bar}", Request.Method.PUT);
        PathPredicate key2 = PathPredicate.of(1, "/foo/{bar}", Request.Method.GET);

        assertEquals(PathPredicate.of(1, "/foo/{bar}", Request.Method.PUT), key1);
        assertEquals(PathPredicate.of(1, "/foo/{bar}", Request.Method.GET), key2);
        assertNotEquals(key1, key2);

        NavigableMap<PathPredicate, PathAction> sortedMap = new TreeMap<>();

        sortedMap.computeIfAbsent(key0, key -> PathAction.empty());
        assertEquals(1, sortedMap.size());
        System.out.printf("%s%n", sortedMap);

        sortedMap.computeIfAbsent(key1, key -> PathAction.empty());
        assertEquals(2, sortedMap.size());
        System.out.printf("%s%n", sortedMap);

        sortedMap.computeIfAbsent(key2, key -> PathAction.empty());
        assertEquals(3, sortedMap.size());
        System.out.printf("%s%n", sortedMap);
    }

    // S10: compareTo compared the results of two comparisons with each other, so two different predicates could
    // compare as equal, and a < b did not mean b > a
    @Test
    void thatTheOrderingAgreesWithEquals() {
        java.util.List<PathPredicate> predicates = new java.util.ArrayList<>();
        for (int index = 0; index < 3; index++) {
            for (Request.Method method : Request.Method.values()) {
                predicates.add(PathPredicate.of(index, "/foo", method));
                predicates.add(PathPredicate.of(index, "/{bar}", method));
            }
        }
        for (PathPredicate a : predicates) {
            for (PathPredicate b : predicates) {
                assertEquals(a.equals(b), a.compareTo(b) == 0, a + " and " + b);
                assertEquals(Integer.signum(a.compareTo(b)), -Integer.signum(b.compareTo(a)), a + " and " + b);
            }
        }
        assertEquals(predicates.size(), new TreeMap<PathPredicate, PathAction>(predicates.stream().collect(java.util.stream.Collectors.toMap(key -> key, key -> PathAction.empty()))).size());
    }
}
