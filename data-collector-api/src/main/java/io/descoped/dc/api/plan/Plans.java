package io.descoped.dc.api.plan;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Body;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Configuration;
import io.descoped.dc.api.node.Console;
import io.descoped.dc.api.node.Delete;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusRetryWhile;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.Identity;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JsonToken;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.Leaf;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Operation;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Parallel;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.Put;
import io.descoped.dc.api.node.Query;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.ResponsePredicate;
import io.descoped.dc.api.node.Sequence;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.XmlToken;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Compiles a {@link Specification} into a {@link Plan}: expands it from its start function along its {@code execute}
 * calls into a tree of addressed {@link PlanStep}s.
 * <p>
 * Each node of a function becomes a step, with its flow steps and its parts as child steps. An {@code Execute} gets
 * the function it calls as a child, so a function reached from two places has two subtrees, at two addresses. The
 * expansion finds three errors, each a {@link Diagnostic}: a specification without its start function
 * ({@value #NO_START_FUNCTION}), an {@code execute} of an id that is no function ({@value #UNKNOWN_FUNCTION}), and
 * functions that execute each other in a cycle ({@value #CYCLE}, once for each cycle, with its path of ids). A function
 * the start function does not reach is not expanded.
 * <p>
 * Because a function is expanded at every place that executes it, a chain of functions that each execute the next
 * from two places doubles the plan at every link. A plan of more than {@value #MAX_STEPS} steps is a fourth error
 * ({@value #TOO_LARGE}): the expansion stops following executes there.
 * <p>
 * {@code SpecificationBuilder.end()} refuses an unknown function and a cycle itself, with an exception, before a
 * specification it builds gets here; a specification made as a record is checked here only.
 */
public final class Plans {

    /**
     * The code of a specification whose start function is not one of its functions.
     */
    public static final String NO_START_FUNCTION = "specification.no-start-function";
    /**
     * The code of an {@code execute} of an id that is no function of the specification.
     */
    public static final String UNKNOWN_FUNCTION = "execute.unknown-function";
    /**
     * The code of functions that execute each other in a cycle.
     */
    public static final String CYCLE = "execute.cycle";
    /**
     * The code of a specification whose plan has more steps than {@link #MAX_STEPS}.
     */
    public static final String TOO_LARGE = "plan.too-large";
    /**
     * The most steps a plan may have.
     */
    public static final int MAX_STEPS = 100_000;

    private static final String EXECUTE_ID = "executeId";
    private static final String STEPS = "steps";
    private static final String QUERY = "query";
    private static final String SPLIT_TO_LIST_QUERY = "splitToListQuery";
    private static final String RESPONSE_VALIDATORS = "responseValidators";
    private static final String BODY_PUBLISHER = "bodyPublisher";

    private final Map<String, Node> functions;
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    // the function ids from the start function to the step being expanded
    private final List<String> callPath = new ArrayList<>();
    // a cycle is reported once, whichever function the expansion entered it by
    private final Set<List<Object>> cyclesReported = new HashSet<>();
    // an unknown execute is reported once, at the first call path that reaches it
    private final Set<List<Object>> unknownsReported = new HashSet<>();
    // the steps made so far; past the limit no execute is followed and the error is reported once
    private int stepCount;
    private boolean tooLarge;

    private Plans(Map<String, Node> functions) {
        this.functions = functions;
    }

    /**
     * Compiles a specification into its plan.
     *
     * @param specification the specification
     * @return the plan and the diagnostics; without a plan when there is an error
     */
    public static Compilation compile(Specification specification) {
        Objects.requireNonNull(specification, "specification");
        Plans plans = new Plans(specification.functions());
        String startId = specification.startFunctionId();
        Node start = startId == null ? null : specification.functions().get(startId);
        if (start == null) {
            return new Compilation(null, List.of(Diagnostic.error(NO_START_FUNCTION, null, "startFunctionId",
                    "The start function " + quoted(startId) + " is not a function of the specification")));
        }
        plans.callPath.add(startId);
        PlanStep root = plans.step(start, StepAddress.of(startId), startId);
        boolean hasError = plans.diagnostics.stream().anyMatch(Diagnostic::isError);
        return new Compilation(hasError ? null : new Plan(specification, root), plans.diagnostics);
    }

    private PlanStep step(Base node, StepAddress address, String functionId) {
        stepCount++;
        Children children = new Children(address, functionId);
        switch (node) {
            case Node flow -> flow(flow, children);
            case Query query -> query(query, children);
            case Condition _ -> {
                // a condition has no nodes under it
            }
            case Leaf leaf -> leaf(leaf, children);
        }
        return new PlanStep(address, node, functionId, children.steps);
    }

    private void flow(Node node, Children children) {
        switch (node) {
            case Operation operation -> operation(operation, children);
            case Paginate(_, _, List<Execute> targets, _, Condition condition, _, _) -> {
                children.steps("targets", targets);
                children.part("condition", condition);
            }
            case Execute execute -> execute(execute, children);
            case Sequence(Query splitToListQuery, Query expectedQuery) -> {
                children.part(SPLIT_TO_LIST_QUERY, splitToListQuery);
                children.part("expectedQuery", expectedQuery);
            }
            case NextPage(Map<String, Query> outputs) -> children.entries("outputs", outputs);
            case Parallel(Query splitQuery, Map<String, Query> variables, List<Node> steps) -> {
                children.part("splitQuery", splitQuery);
                children.entries("variables", variables);
                children.steps(STEPS, steps);
            }
            case ForEach(Query splitToListQuery, List<Node> steps) -> {
                children.part(SPLIT_TO_LIST_QUERY, splitToListQuery);
                children.steps(STEPS, steps);
            }
            case Process _, Console _, AddContent _, Publish _ -> {
                // no nodes under it
            }
        }
    }

    // the parts that only some operations have come first, as the records give them
    private void operation(Operation operation, Children children) {
        switch (operation) {
            case Get get -> children.parts("retryWhile", get.retryWhile());
            case Post post -> children.part(BODY_PUBLISHER, post.bodyPublisher());
            case Put put -> children.part(BODY_PUBLISHER, put.bodyPublisher());
            case Delete _ -> {
                // no part of its own
            }
        }
        children.parts(RESPONSE_VALIDATORS, operation.responseValidators());
        children.steps(STEPS, operation.steps());
    }

    private void execute(Execute execute, Children children) {
        String id = execute.executeId();
        Node function = id == null ? null : functions.get(id);
        if (function == null) {
            report(unknownsReported, List.of(children.functionId, local(children.address)),
                    Diagnostic.error(UNKNOWN_FUNCTION, children.address, EXECUTE_ID,
                            "The execute calls " + quoted(id) + ", which is not a function of the specification"));
        } else if (callPath.contains(id)) {
            List<String> cycle = new ArrayList<>(callPath.subList(callPath.indexOf(id), callPath.size()));
            cycle.add(id);
            report(cyclesReported, canonical(cycle),
                    Diagnostic.error(CYCLE, children.address, EXECUTE_ID,
                            "The functions execute each other in a cycle: " + String.join(" -> ", cycle)));
        } else if (stepCount >= MAX_STEPS) {
            if (!tooLarge) {
                tooLarge = true;
                diagnostics.add(Diagnostic.error(TOO_LARGE, null, null, "The plan has more than " + MAX_STEPS
                        + " steps: a function is expanded at every place that executes it"));
            }
        } else {
            callPath.add(id);
            children.steps.add(step(function, children.address.function(id), id));
            callPath.removeLast();
        }
        children.entries("inputVariables", execute.inputVariables());
    }

    private static void query(Query query, Children children) {
        switch (query) {
            case RegEx(Query inner, _) -> children.part(QUERY, inner);
            case Eval(Query inner, _, _) -> children.part(QUERY, inner);
            case JqPath _, XPath _, Body _, JsonToken _, XmlToken _ -> {
                // no query under it
            }
        }
    }

    private static void leaf(Leaf leaf, Children children) {
        switch (leaf) {
            case HttpStatusValidation(Map<HttpStatus, List<ResponsePredicate>> success, _) ->
                    success.forEach((status, predicates) ->
                            children.parts("success", String.valueOf(status.code()), predicates));
            case BodyContains(Query query, _) -> children.part(QUERY, query);
            case BodyPublisher(_, BodyPublisherProducer plainText, BodyPublisherProducer urlEncodedData, _) -> {
                children.part("plainText", plainText);
                children.part("urlEncodedData", urlEncodedData);
            }
            case HttpStatusRetryWhile _, StringBodyPublisherProducer _, JwtTokenBodyPublisherProducer _,
                 Configuration _, Identity _ -> {
                // no node under it that runs: the identity of a JWT producer is read, not executed
            }
        }
    }

    private void report(Set<List<Object>> reported, List<Object> key, Diagnostic diagnostic) {
        if (reported.add(key)) {
            diagnostics.add(diagnostic);
        }
    }

    // the segments of an address after its last function: where a step is inside its function
    private static List<StepAddress.Segment> local(StepAddress address) {
        List<StepAddress.Segment> segments = address.segments();
        int last = 0;
        for (int i = 0; i < segments.size(); i++) {
            if (segments.get(i) instanceof StepAddress.Function) {
                last = i;
            }
        }
        return segments.subList(last + 1, segments.size());
    }

    // a cycle from its least id, without the id that closes it, so the cycle entered by any of its functions is one
    private static List<Object> canonical(List<String> cycle) {
        List<String> open = cycle.subList(0, cycle.size() - 1);
        int least = open.indexOf(open.stream().min(String::compareTo).orElseThrow());
        List<Object> rotated = new ArrayList<>(open.subList(least, open.size()));
        rotated.addAll(open.subList(0, least));
        return rotated;
    }

    private static String quoted(String id) {
        return id == null ? "null" : "'" + id + "'";
    }

    // the child steps of one step, added in the order the node gives them; a field that holds no node adds none
    private final class Children {
        private final StepAddress address;
        private final String functionId;
        private final List<PlanStep> steps = new ArrayList<>();

        private Children(StepAddress address, String functionId) {
            this.address = address;
            this.functionId = functionId;
        }

        void part(String field, Base node) {
            if (node != null) {
                steps.add(step(node, address.part(field), functionId));
            }
        }

        void parts(String field, List<? extends Base> nodes) {
            StepAddress list = address.part(field);
            for (int i = 0; i < nodes.size(); i++) {
                if (nodes.get(i) != null) {
                    steps.add(step(nodes.get(i), list.index(i), functionId));
                }
            }
        }

        void parts(String field, String key, List<? extends Base> nodes) {
            StepAddress list = address.part(field).key(key);
            for (int i = 0; i < nodes.size(); i++) {
                if (nodes.get(i) != null) {
                    steps.add(step(nodes.get(i), list.index(i), functionId));
                }
            }
        }

        void entries(String field, Map<String, ? extends Base> nodes) {
            StepAddress map = address.part(field);
            nodes.forEach((key, node) -> {
                if (node != null) {
                    steps.add(step(node, map.key(key), functionId));
                }
            });
        }

        void steps(String field, List<? extends Node> nodes) {
            for (int i = 0; i < nodes.size(); i++) {
                if (nodes.get(i) != null) {
                    steps.add(step(nodes.get(i), address.step(field, i), functionId));
                }
            }
        }
    }
}
