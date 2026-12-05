package io.descoped.dc.api.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The address of one step of the model of a specification ({@code io.descoped.dc.api.model}): where the step is,
 * from a function, along the call path when the finding depends on it; or where a part of a login is, from the login.
 * <p>
 * The address is its segments. Its text form, for people, is the function ids on the call path joined by {@code /};
 * then {@code #} and the index path of a step inside the last function ({@code #0}, and {@code #0.1} for a step in
 * the block of a step); a part of a step that is not a step (a query, an accept, a body, a retry) is named by its
 * field as {@code :field}, an element of a list field as {@code :field[2]} and an entry of a map field as
 * {@code :field[name]}, and parts nest. Field names are the record component names of the model. For example:
 * <pre>
 * loop                                  a function
 * loop#0                                its first step, the call of a paginate
 * list#1.0:split:input                  the input of the split of a step in the block of the second step
 * list#1/document#0                     the first step of the function the second step of list calls
 * page:accept[0]                        the first accept of a request
 * auth moveit:requests[0]:next[1]       the second next of the first request of the login moveit
 * </pre>
 * Nothing parses the text form: a function id may hold any character. The text holds function ids, field names,
 * indexes and the keys of map fields (variable names and status codes), never a text of the specification.
 *
 * @param segments the segments, the first a {@link Function} or a {@link Login}, and no other a {@link Login}
 */
public record StepAddress(List<Segment> segments) {

    /**
     * Creates an address, with an unmodifiable copy of its segments.
     *
     * @param segments the segments
     * @throws IllegalArgumentException if there are no segments, the first is neither a {@link Function} nor a
     *                                  {@link Login}, or a later one is a {@link Login}
     */
    public StepAddress {
        segments = List.copyOf(segments);
        if (segments.isEmpty() || !(segments.getFirst() instanceof Function || segments.getFirst() instanceof Login)) {
            throw new IllegalArgumentException("An address starts with a function or a login");
        }
        if (segments.stream().skip(1).anyMatch(Login.class::isInstance)) {
            throw new IllegalArgumentException("Only the first segment of an address is a login");
        }
    }

    /**
     * The address of a function.
     *
     * @param functionId the function's id
     * @return the address
     */
    public static StepAddress of(String functionId) {
        return new StepAddress(List.of(new Function(functionId)));
    }

    /**
     * The address of a login, whose parts are addressed from it as those of a function are.
     *
     * @param loginId the login's id
     * @return the address
     */
    public static StepAddress login(String loginId) {
        return new StepAddress(List.of(new Login(loginId)));
    }

    /**
     * The address of the function a {@code call} at this address calls.
     *
     * @param functionId the function's id
     * @return the address
     */
    public StepAddress function(String functionId) {
        return with(new Function(functionId));
    }

    /**
     * The address of a step in the block of the step or function at this address.
     *
     * @param field the list field that holds the step, such as {@code steps}
     * @param index the step's index in the list
     * @return the address
     */
    public StepAddress step(String field, int index) {
        return with(new Step(field, index));
    }

    /**
     * The address of a part, a record that is not a step, in a field of the record at this address.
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
     * The segments after the address's last function, or after its login: where the step is inside the function it
     * is in. The steps of a function reached from two places have two addresses and the same place in the function.
     *
     * @return the segments, empty for the address of a function or a login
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
                case Login(String id) -> text.append("auth ").append(id);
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
    public sealed interface Segment permits Function, Login, Step, Part, Index, Key {
    }

    /**
     * A function on the call path: the first function of the address, or the function a {@code call} calls.
     *
     * @param id the function's id
     */
    public record Function(String id) implements Segment {
    }

    /**
     * A login, the first segment of the address of one of its parts.
     *
     * @param id the login's id
     */
    public record Login(String id) implements Segment {
    }

    /**
     * A step in a list field of a function or a step, such as the steps of a request or of an {@code items} block.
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
     * A part: the field of a record that holds a record that is not a step, or a list or map of them.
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
