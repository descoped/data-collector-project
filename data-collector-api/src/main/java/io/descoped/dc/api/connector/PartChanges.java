package io.descoped.dc.api.connector;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The parts of a walk's state a commit changes ({@link WalkContext#commit}): those it puts, each with its new state as
 * JSON, and those it removes, such as a drive that is gone. A part put and removed in one value is as the last call
 * says. A value: each method gives a new one.
 */
public final class PartChanges {

    private static final PartChanges NONE = new PartChanges(Map.of(), Set.of());

    private final Map<String, String> puts;
    private final Set<String> removes;

    private PartChanges(Map<String, String> puts, Set<String> removes) {
        this.puts = puts;
        this.removes = removes;
    }

    /**
     * No change: a commit of a batch that leaves every part as it was.
     *
     * @return the changes
     */
    public static PartChanges none() {
        return NONE;
    }

    /**
     * These changes, and a part put with its state.
     *
     * @param part  the part's key
     * @param state its state, JSON
     * @return new changes
     * @throws NullPointerException if the key or the state is {@code null}
     */
    public PartChanges put(String part, String state) {
        Objects.requireNonNull(part, "part");
        Objects.requireNonNull(state, "state");
        Map<String, String> morePuts = new LinkedHashMap<>(puts);
        morePuts.put(part, state);
        Set<String> fewerRemoves = new LinkedHashSet<>(removes);
        fewerRemoves.remove(part);
        return new PartChanges(Collections.unmodifiableMap(morePuts), Collections.unmodifiableSet(fewerRemoves));
    }

    /**
     * These changes, and a part removed.
     *
     * @param part the part's key
     * @return new changes
     * @throws NullPointerException if the key is {@code null}
     */
    public PartChanges remove(String part) {
        Objects.requireNonNull(part, "part");
        Map<String, String> fewerPuts = new LinkedHashMap<>(puts);
        fewerPuts.remove(part);
        Set<String> moreRemoves = new LinkedHashSet<>(removes);
        moreRemoves.add(part);
        return new PartChanges(Collections.unmodifiableMap(fewerPuts), Collections.unmodifiableSet(moreRemoves));
    }

    /**
     * The parts put, each with its state, in the order put.
     *
     * @return the parts
     */
    public Map<String, String> puts() {
        return puts;
    }

    /**
     * The parts removed, in the order removed.
     *
     * @return the keys
     */
    public Set<String> removes() {
        return removes;
    }

    /**
     * Whether no part changes.
     *
     * @return whether it is empty
     */
    public boolean isEmpty() {
        return puts.isEmpty() && removes.isEmpty();
    }

    /**
     * Whether other changes put and remove the same.
     *
     * @param other the other
     * @return whether they are the same
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof PartChanges that && puts.equals(that.puts) && removes.equals(that.removes);
    }

    /**
     * The hash of what is put and removed.
     *
     * @return the hash
     */
    @Override
    public int hashCode() {
        return Objects.hash(puts, removes);
    }

    /**
     * The keys put and removed, without a state: a state may hold a link of the source.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "PartChanges[puts=" + puts.keySet() + ", removes=" + removes + "]";
    }
}
