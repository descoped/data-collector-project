package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Console;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Parallel;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.Query;
import io.descoped.dc.api.node.Sequence;
import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Lowers the steps of a request to today's nodes. An {@code Items} becomes a {@code Sequence} with its split and key,
 * then a {@code Parallel} with the same split, the key as the variable {@code position} before the item's own
 * variables, and the item's steps followed by a {@code Publish} of the position. The {@code Next} steps of a function
 * become one {@code NextPage}, between the {@code Sequence} and the {@code Parallel} of its first {@code Items}, or
 * where the first of them is when the function has no {@code Items}; their names are the function's
 * {@code returnVariables}. A {@code Store} becomes an {@code AddContent} at the position, a {@code Call} an
 * {@code Execute}, an {@code Each} a {@code ForEach}, a process a {@code Process} and a console a {@code Console}.
 */
final class StepLowering {

    static final String STEPS = "steps";
    static final String POSITION = "position";
    private static final String SPLIT = "split";
    private static final String VARIABLES = "variables";

    private final QueryLowering queries;
    private final Findings findings;

    StepLowering(QueryLowering queries, Findings findings) {
        this.queries = queries;
        this.findings = findings;
    }

    /**
     * Lowers the steps of a function.
     *
     * @param functionId the function's id
     * @param steps      the function's steps
     * @return the nodes and the names of the next steps
     */
    FunctionSteps function(String functionId, List<Step> steps) {
        StepAddress function = StepAddress.of(functionId);
        Map<String, Query> outputs = outputs(function, steps);
        boolean hasItems = steps.stream().anyMatch(Items.class::isInstance);
        NextPage nextPage = outputs.isEmpty() ? null : new NextPage(outputs);
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            StepAddress at = function.step(STEPS, i);
            if (step instanceof Items items) {
                items(items, at, nextPage, nodes);
                nextPage = null;
            } else if (step instanceof Next) {
                if (!hasItems && nextPage != null) {
                    nodes.add(nextPage);
                    nextPage = null;
                }
            } else {
                step(step, at, nodes);
            }
        }
        return new FunctionSteps(nodes, List.copyOf(outputs.keySet()));
    }

    // the queries of the next steps of a function, by name, in order
    private Map<String, Query> outputs(StepAddress function, List<Step> steps) {
        Map<String, Query> outputs = new LinkedHashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i) instanceof Next next) {
                outputs.put(next.name(), queries.query(next.query(), function.step(STEPS, i).part("query")));
            }
        }
        return outputs;
    }

    /**
     * Lowers a call.
     *
     * @param call the call
     * @param at   the call's address
     * @return the {@code Execute}
     */
    Execute call(Call call, StepAddress at) {
        Map<String, Query> arguments = new LinkedHashMap<>();
        call.arguments().forEach((name, query) ->
                arguments.put(name, queries.query(query, at.part("arguments").key(name))));
        return new Execute(call.target(), call.require(), arguments);
    }

    // the steps under an Items or an Each
    private List<Node> steps(List<Step> steps, StepAddress parent) {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            step(steps.get(i), parent.step(STEPS, i), nodes);
        }
        return nodes;
    }

    // a next step is directly in its function in a checked model, and the function lowers it
    private void step(Step step, StepAddress at, List<Node> into) {
        switch (step) {
            case Items items -> items(items, at, null, into);
            case Next _ -> throw new IllegalStateException("A next step of a checked model is in its function");
            case Call call -> into.add(call(call, at));
            case Store store -> into.add(store(store));
            case Each each -> into.add(new ForEach(queries.query(each.split(), at.part(SPLIT)),
                    steps(each.steps(), at)));
            case ProcessStep process ->
                    into.add(new Process(process.processor(), new LinkedHashSet<>(process.yields())));
            case io.descoped.dc.api.model.Console _ -> into.add(new Console());
        }
    }

    // the Sequence, the function's NextPage when it has one, and the Parallel
    private void items(Items items, StepAddress at, NextPage nextPage, List<Node> into) {
        Query split = queries.query(items.split(), at.part(SPLIT));
        Query key = queries.query(items.key(), at.part("key"));
        Map<String, Query> variables = new LinkedHashMap<>();
        variables.put(POSITION, key);
        items.variables().forEach((name, query) -> {
            if (POSITION.equals(name)) {
                findings.error(LoweringCodes.RESERVED_NAME, at, VARIABLES + "[" + name + "]",
                        "The variable " + POSITION + " of items is its key");
            } else {
                variables.put(name, queries.query(query, at.part(VARIABLES).key(name)));
            }
        });
        List<Node> pipes = steps(items.steps(), at);
        pipes.add(new Publish(position()));
        into.add(new Sequence(split, key));
        if (nextPage != null) {
            into.add(nextPage);
        }
        into.add(new Parallel(split, variables, pipes));
    }

    private static AddContent store(Store store) {
        Map<String, Object> state = new LinkedHashMap<>();
        store.state().forEach((name, value) -> state.put(name, Values.text(value)));
        return new AddContent(position(), Values.template(store.key()), state);
    }

    private static io.descoped.dc.api.node.Expression position() {
        return new io.descoped.dc.api.node.Expression("${" + POSITION + "}");
    }

    /**
     * The nodes of a function's steps, and the names of its next steps.
     *
     * @param nodes           the nodes
     * @param returnVariables the names of the next steps, in order
     */
    record FunctionSteps(List<Node> nodes, List<String> returnVariables) {
    }
}
