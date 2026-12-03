package io.descoped.dc.api.plan;

import io.descoped.dc.api.Specification;

import java.util.Objects;

/**
 * A specification expanded from its start function along its {@code execute} calls: the root step is the start
 * function, and every step under it has its address. A plan is immutable, so the threads of a run, and many runs,
 * share it. Made by {@link Plans#compile(Specification)}.
 *
 * @param specification the specification the plan was compiled from
 * @param root          the step of the start function
 */
public record Plan(Specification specification, PlanStep root) {

    /**
     * Creates a plan.
     *
     * @param specification the specification
     * @param root          the step of the start function
     * @throws NullPointerException if either is {@code null}
     */
    public Plan {
        Objects.requireNonNull(specification, "specification");
        Objects.requireNonNull(root, "root");
    }

    /**
     * The specification's id and the root's address.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Plan[specification=" + specification.id() + ", root=" + root.address() + "]";
    }
}
