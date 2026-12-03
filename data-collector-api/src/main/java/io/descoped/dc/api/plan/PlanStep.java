package io.descoped.dc.api.plan;

import io.descoped.dc.api.node.Base;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One step of a {@link Plan}: a node of the specification at one place of the expansion. Two equal nodes at two places
 * are two steps, and a child is found by where it is (its field, and its index or key), never by comparing nodes.
 * <p>
 * The children are the flow steps under the node ({@code steps}, {@code targets}), its parts (queries, conditions,
 * validators, the body, producers, response predicates), and for an {@code Execute} the function it calls. They are
 * unmodifiable and in the order of the node's record components and their lists and maps. A field that holds no node
 * has no child.
 *
 * @param address    the step's address
 * @param node       the node
 * @param functionId the id of the function the step is in
 * @param children   the child steps
 */
public record PlanStep(StepAddress address, Base node, String functionId, List<PlanStep> children) {

    /**
     * Creates a step, with an unmodifiable copy of its children.
     *
     * @param address    the step's address
     * @param node       the node
     * @param functionId the id of the function the step is in
     * @param children   the child steps, each with an address under this one
     * @throws NullPointerException if the address or the node is {@code null}
     */
    public PlanStep {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(node, "node");
        children = List.copyOf(children);
    }

    /**
     * The node's kind, such as {@code Get} or {@code JqPath}.
     *
     * @return the kind
     */
    public String kind() {
        return node.kind();
    }

    /**
     * The part in a field that holds one node, such as the {@code condition} of a paginate or the
     * {@code splitQuery} of a parallel.
     *
     * @param field the field
     * @return the child, or {@code null} when the field holds no node
     */
    public PlanStep child(String field) {
        return find(new StepAddress.Part(field), null);
    }

    /**
     * The part in an entry of a map field, such as an input variable of an execute.
     *
     * @param field the map field
     * @param key   the entry's key, as text
     * @return the child, or {@code null} when the entry holds no node
     */
    public PlanStep child(String field, String key) {
        return find(new StepAddress.Part(field), new StepAddress.Key(key));
    }

    /**
     * The children of a list field, in order: the flow steps of {@code steps} or {@code targets}, or the parts of a
     * list of parts such as {@code responseValidators}.
     *
     * @param field the list field
     * @return the children, empty when the field holds none
     */
    public List<PlanStep> children(String field) {
        List<PlanStep> found = new ArrayList<>();
        for (PlanStep child : children) {
            List<StepAddress.Segment> where = where(child);
            boolean inField = switch (where.getFirst()) {
                case StepAddress.Step(String list, _) -> where.size() == 1 && list.equals(field);
                case StepAddress.Part(String part) -> where.size() == 2 && part.equals(field)
                        && where.get(1) instanceof StepAddress.Index;
                case StepAddress.Function _, StepAddress.Index _, StepAddress.Key _ -> false;
            };
            if (inField) {
                found.add(child);
            }
        }
        return List.copyOf(found);
    }

    /**
     * The parts of the list in an entry of a map field, in order, such as the response predicates of a status code.
     *
     * @param field the map field
     * @param key   the entry's key, as text
     * @return the children, empty when the entry holds none
     */
    public List<PlanStep> children(String field, String key) {
        List<StepAddress.Segment> prefix = List.of(new StepAddress.Part(field), new StepAddress.Key(key));
        List<PlanStep> found = new ArrayList<>();
        for (PlanStep child : children) {
            List<StepAddress.Segment> where = where(child);
            if (where.size() == 3 && where.subList(0, 2).equals(prefix) && where.get(2) instanceof StepAddress.Index) {
                found.add(child);
            }
        }
        return List.copyOf(found);
    }

    /**
     * The function an {@code Execute} step calls.
     *
     * @return the function's step, or {@code null} when this step calls none
     */
    public PlanStep target() {
        for (PlanStep child : children) {
            List<StepAddress.Segment> where = where(child);
            if (where.size() == 1 && where.getFirst() instanceof StepAddress.Function) {
                return child;
            }
        }
        return null;
    }

    // the child whose address under this one is the field, then the key when one is given
    private PlanStep find(StepAddress.Segment field, StepAddress.Segment key) {
        List<StepAddress.Segment> wanted = key == null ? List.of(field) : List.of(field, key);
        for (PlanStep child : children) {
            if (where(child).equals(wanted)) {
                return child;
            }
        }
        return null;
    }

    // the segments of a child's address after this step's
    private List<StepAddress.Segment> where(PlanStep child) {
        List<StepAddress.Segment> segments = child.address().segments();
        return segments.subList(address.segments().size(), segments.size());
    }

    /**
     * The address, the kind and the number of children, without the node: a node may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "PlanStep[address=" + address + ", kind=" + kind() + ", functionId=" + functionId
                + ", children=" + children.size() + "]";
    }
}
