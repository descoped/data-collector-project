package io.descoped.dc.api.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The address of one step of a {@link Plan}: where the step is, from the start function, along the call path.
 * <p>
 * The address is its segments. Its text form, for people, is the function ids on the call path joined by {@code /};
 * then {@code #} and the index path of a flow step inside the last function ({@code #0}, and {@code #0.1} for a step
 * under a step); a part of a step that is not a flow step (a query, a condition, a validator, a body, a producer, a
 * response predicate) is named by its field as {@code :field}, an element of a list field as {@code :field[2]} and an
 * entry of a map field as {@code :field[name]}, and parts nest. Field names are the record component names of the
 * node. For example:
 * <pre>
 * loop                                  the start function
 * loop:condition                        its condition
 * loop#0                                its first target, an Execute
 * loop#0/fetch-page                     the function that Execute calls
 * loop#0/fetch-page#1                   that function's second step
 * loop#0/fetch-page#1:splitQuery        the split query of that step
 * page:responseValidators[0]:success[200][0]:query
 * </pre>
 * A function reached from two places has two addresses. Nothing parses the text form: a function id may hold any
 * character. The text holds function ids, field names, indexes and the keys of map fields (variable names and status
 * codes), never a node's text.
 *
 * @param segments the segments, the first a {@link Function}
 */
public record StepAddress(List<Segment> segments) {

    /**
     * Creates an address, with an unmodifiable copy of its segments.
     *
     * @param segments the segments
     * @throws IllegalArgumentException if there are no segments, or the first is not a {@link Function}
     */
    public StepAddress {
        segments = List.copyOf(segments);
        if (segments.isEmpty() || !(segments.getFirst() instanceof Function)) {
            throw new IllegalArgumentException("An address starts with a function");
        }
    }

    /**
     * The address of a start function.
     *
     * @param functionId the function's id
     * @return the address
     */
    public static StepAddress of(String functionId) {
        return new StepAddress(List.of(new Function(functionId)));
    }

    /**
     * The address of the function an {@code Execute} at this address calls.
     *
     * @param functionId the function's id
     * @return the address
     */
    public StepAddress function(String functionId) {
        return with(new Function(functionId));
    }

    /**
     * The address of a flow step under the step at this address.
     *
     * @param field the list field that holds the flow step, such as {@code steps} or {@code targets}
     * @param index the step's index in the list
     * @return the address
     */
    public StepAddress step(String field, int index) {
        return with(new Step(field, index));
    }

    /**
     * The address of a part, a node that is not a flow step, in a field of the node at this address.
     *
     * @param field the field
     * @return the address
     */
    public StepAddress part(String field) {
        return with(new Part(field));
    }

    /**
     * The address of an element of the list at this address.
     *
     * @param index the element's index
     * @return the address
     */
    public StepAddress index(int index) {
        return with(new Index(index));
    }

    /**
     * The address of an entry of the map at this address.
     *
     * @param key the entry's key, as text
     * @return the address
     */
    public StepAddress key(String key) {
        return with(new Key(key));
    }

    /**
     * The segments after the address's last function: where the step is inside the function it is in. The steps of
     * a function reached from two places have two addresses and the same place in the function.
     *
     * @return the segments, empty for the address of a function
     */
    public List<Segment> inFunction() {
        int last = 0;
        for (int i = 0; i < segments.size(); i++) {
            if (segments.get(i) instanceof Function) {
                last = i;
            }
        }
        return segments.subList(last + 1, segments.size());
    }

    private StepAddress with(Segment segment) {
        List<Segment> extended = new ArrayList<>(segments.size() + 1);
        extended.addAll(segments);
        extended.add(segment);
        return new StepAddress(extended);
    }

    /**
     * The address's text form, as the type's description gives it.
     *
     * @return the text
     */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();
        Segment previous = null;
        for (Segment segment : segments) {
            switch (segment) {
                case Function(String id) -> text.append(previous == null ? "" : "/").append(id);
                case Step(_, int index) -> text.append(previous instanceof Step ? "." : "#").append(index);
                case Part(String field) -> text.append(':').append(field);
                case Index(int index) -> text.append('[').append(index).append(']');
                case Key(String key) -> text.append('[').append(key).append(']');
            }
            previous = segment;
        }
        return text.toString();
    }

    /**
     * A segment of an address.
     */
    public sealed interface Segment permits Function, Step, Part, Index, Key {
    }

    /**
     * A function on the call path: the start function, or the function an {@code Execute} calls.
     *
     * @param id the function's id
     */
    public record Function(String id) implements Segment {
    }

    /**
     * A flow step in a list field of a flow node, such as a step of an operation or a target of a paginate.
     *
     * @param field the list field
     * @param index the step's index in the list
     */
    public record Step(String field, int index) implements Segment {
        /**
         * Creates the segment.
         *
         * @param field the list field
         * @param index the step's index in the list
         */
        public Step {
            Objects.requireNonNull(field, "field");
        }
    }

    /**
     * A part: the field of a node that holds a node that is not a flow step, or a list or map of them.
     *
     * @param field the field
     */
    public record Part(String field) implements Segment {
        /**
         * Creates the segment.
         *
         * @param field the field
         */
        public Part {
            Objects.requireNonNull(field, "field");
        }
    }

    /**
     * An element of a list.
     *
     * @param index the element's index
     */
    public record Index(int index) implements Segment {
    }

    /**
     * An entry of a map.
     *
     * @param key the entry's key, as text
     */
    public record Key(String key) implements Segment {
    }
}
