package io.descoped.dc.test.plan;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Configuration;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.FormEncoding;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.Identity;
import io.descoped.dc.api.node.Leaf;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Query;
import io.descoped.dc.api.node.ResponsePredicate;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.Validator;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.plan.Plans;

import java.util.List;
import java.util.Map;

/**
 * The plan step of one node, for a test that executes a node, or evaluates a query, outside a worker. The node is put
 * in a specification of one function, the specification is compiled ({@link Plans#compile(Specification)}), and the
 * node's step is taken from the plan, so the step and its children are what a worker would run. A flow node is the
 * function; any other node is a part of the smallest function that holds it (a query is the split query of a
 * {@code ForEach}, a condition the condition of a {@code Paginate}, and so on). Only the tests of today's handlers use
 * it, and it goes with them.
 */
public final class PlanSteps {

    private static final String FUNCTION = "node";

    private PlanSteps() {
    }

    /**
     * The plan step of a node.
     *
     * @param node the node
     * @return the node's step, with its children
     * @throws io.descoped.dc.api.plan.PlanException if the node does not compile alone: an {@code Execute}, or a
     *                                               node with one under it, needs the function it calls
     * @throws IllegalArgumentException              for a configuration or an identity, which are read, not executed
     */
    public static PlanStep of(Base node) {
        return switch (node) {
            case Node flow -> function(flow);
            case Query query -> function(new ForEach(query, List.of())).child("splitToListQuery");
            case Condition condition ->
                    function(new Paginate(FUNCTION, Map.of(), List.of(), 0, condition, false, null)).child("condition");
            case Leaf leaf -> leaf(leaf);
        };
    }

    private static PlanStep leaf(Leaf leaf) {
        return switch (leaf) {
            case Validator validator ->
                    function(new Get(FUNCTION, null, Map.of(), List.of(), List.of(validator), List.of(), List.of()))
                            .children("responseValidators").getFirst();
            case ResponsePredicate predicate ->
                    of(new HttpStatusValidation(Map.of(HttpStatus.HTTP_OK, List.of(predicate)), List.of()))
                            .children("success", String.valueOf(HttpStatus.HTTP_OK.code())).getFirst();
            case BodyPublisher body ->
                    function(new Post(FUNCTION, null, Map.of(), body, List.of(), List.of(), List.of()))
                            .child("bodyPublisher");
            case BodyPublisherProducer producer ->
                    of(new BodyPublisher(FormEncoding.TEXT_PLAIN, producer, null, List.of())).child("plainText");
            case Configuration _, Identity _ ->
                    throw new IllegalArgumentException("A " + leaf.kind() + " is read, not executed");
        };
    }

    // the root step of a specification whose one function, the start function, is the node
    private static PlanStep function(Node function) {
        Specification specification = new Specification(FUNCTION, "one node", new FlowContext(Map.of(), Map.of(), Map.of()),
                new Security(null, List.of()), FUNCTION, Map.of(FUNCTION, function));
        return Plans.compile(specification).orElseThrow().root();
    }
}
