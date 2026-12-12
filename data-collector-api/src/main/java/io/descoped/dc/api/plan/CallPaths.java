package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The checks of {@link ModelChecks} that depend on the call path: the model followed from its start function along
 * its calls, depth first, with the address of each step from the start function. It finds functions that call each
 * other in a cycle (once for each cycle, which is not followed), a store that a call path reaches outside any items
 * step, and an items step that a call path reaches inside items or each through a call; each step is reported once,
 * at the first call path that reaches it so. It counts the steps it visits: past {@link ModelChecks#MAX_STEPS}, or an
 * address deeper than {@link ModelChecks#MAX_DEPTH}, it stops with an error. It walks without recursion, so a deep
 * model cannot overflow the stack.
 */
final class CallPaths {

    private final Map<String, Function> functions;
    private final CheckFindings findings;
    private final Deque<Work> pending = new ArrayDeque<>();
    // the ids of the functions on the call path to the step being visited, from the start function
    private final List<String> path = new ArrayList<>();
    private final Set<String> onPath = new HashSet<>();
    private final Set<String> reached = new LinkedHashSet<>();
    private int visited;

    private CallPaths(Map<String, Function> functions, CheckFindings findings) {
        this.functions = functions;
        this.findings = findings;
    }

    /**
     * Follows the model from its start function.
     *
     * @param functions the functions by id
     * @param start     the start function, one of them
     * @param findings  where the diagnostics go
     * @return the ids of the functions a call path reaches; all of them only when the walk was not stopped
     */
    static Set<String> follow(Map<String, Function> functions, Function start, CheckFindings findings) {
        CallPaths paths = new CallPaths(functions, findings);
        paths.pending.push(new Enter(start, StepAddress.of(start.id()), Context.OUTSIDE));
        paths.run();
        return paths.reached;
    }

    private void run() {
        while (!pending.isEmpty() && !findings.isTooLarge()) {
            switch (pending.pop()) {
                case Enter enter -> enter(enter);
                case Exit(String id) -> {
                    path.removeLast();
                    onPath.remove(id);
                }
                case Visit visit -> visit(visit);
            }
        }
    }

    private void enter(Enter enter) {
        Function function = enter.function();
        reached.add(function.id());
        path.add(function.id());
        onPath.add(function.id());
        pending.push(new Exit(function.id()));
        // the context a function starts in is its caller's: inherited when it is not outside
        boolean inherited = enter.context() != Context.OUTSIDE;
        switch (function) {
            case Request request -> pushAll(request.steps(), enter.at(), enter.context(), inherited);
            case Feed feed -> pushAll(feed.steps(), enter.at(), enter.context(), inherited);
            case Crawl _, Connector _ -> {
                // a crawl and a connector have no steps and call nothing
            }
            case Journey journey -> pushAll(journey.steps(), enter.at(), enter.context(), inherited);
        }
    }

    private void visit(Visit visit) {
        if (++visited > ModelChecks.MAX_STEPS) {
            findings.tooLarge("The checks follow at most " + ModelChecks.MAX_STEPS
                    + " steps along the call paths, and the specification has more: a function is followed at every"
                    + " place that calls it");
            return;
        }
        StepAddress at = visit.at();
        Context context = visit.context();
        switch (visit.step()) {
            case Call call -> call(call, visit);
            case Items items -> {
                if (context != Context.OUTSIDE && visit.inherited()) {
                    findings.errorOnce(once(ModelCheckCodes.NESTED_ITEMS, at), ModelCheckCodes.NESTED_ITEMS, at,
                            null, "An items step is reached inside another items step or an each step, through"
                                    + " the calls on its path");
                }
                pushAll(items.steps(), at, Context.ITEMS, false);
            }
            // an items step under an each step of the same function is reported where it is written
            case Each each -> pushAll(each.steps(), at, context == Context.OUTSIDE ? Context.EACH : context, false);
            case StoreStep _ when context != Context.ITEMS ->
                    findings.errorOnce(once(ModelCheckCodes.STORE_OUTSIDE_ITEMS, at),
                            ModelCheckCodes.STORE_OUTSIDE_ITEMS, at, null, "A store step is reached outside any"
                                    + " items step on this call path, so it has no item to store for");
            default -> {
                // a store in an items step and a process do not depend on the call path
            }
        }
    }

    private void call(Call call, Visit visit) {
        Function target = functions.get(call.target());
        if (target == null) {
            // a call of a function the specification does not have is reported where it is written
            return;
        }
        if (onPath.contains(target.id())) {
            List<String> cycle = new ArrayList<>(path.subList(path.indexOf(target.id()), path.size()));
            cycle.add(target.id());
            findings.errorOnce(canonical(cycle), ModelCheckCodes.CYCLE, visit.at(), FunctionShape.TARGET,
                    "The functions call each other in a cycle: " + String.join(" -> ", cycle));
            return;
        }
        push(new Enter(target, visit.at().function(target.id()), visit.context()));
    }

    private void pushAll(List<Step> steps, StepAddress parent, Context context, boolean inherited) {
        for (int i = steps.size() - 1; i >= 0; i--) {
            push(new Visit(steps.get(i), parent.step(FunctionShape.STEPS, i), context, inherited));
        }
    }

    private void push(Work work) {
        StepAddress at = switch (work) {
            case Enter enter -> enter.at();
            case Visit visit -> visit.at();
            case Exit _ -> null;
        };
        if (at != null && at.segments().size() > ModelChecks.MAX_DEPTH) {
            findings.tooLarge(ModelChecks.TOO_DEEP);
            return;
        }
        pending.push(work);
    }

    // a step is reported once for a code, whichever call path reaches it: by its function and its place there
    private static List<Object> once(String code, StepAddress at) {
        List<StepAddress.Segment> segments = at.segments();
        int last = segments.size() - at.inFunction().size() - 1;
        return List.of(code, segments.get(last), List.copyOf(at.inFunction()));
    }

    // a cycle from its least id, without the id that closes it, so the cycle entered by any of its functions is one
    private static List<Object> canonical(List<String> cycle) {
        List<String> open = cycle.subList(0, cycle.size() - 1);
        int least = open.indexOf(open.stream().min(String::compareTo).orElseThrow());
        List<Object> rotated = new ArrayList<>();
        rotated.add(ModelCheckCodes.CYCLE);
        rotated.addAll(open.subList(least, open.size()));
        rotated.addAll(open.subList(0, least));
        return rotated;
    }

    // where a step is: outside any items or each step, inside items, or inside an each step outside any items step
    private enum Context {
        OUTSIDE, ITEMS, EACH
    }

    private sealed interface Work permits Enter, Exit, Visit {
    }

    // a function entered from its caller, with the caller's context
    private record Enter(Function function, StepAddress at, Context context) implements Work {
    }

    // the end of a function: it leaves the call path
    private record Exit(String id) implements Work {
    }

    // a step at its address from the start function; inherited when the items or each step it is inside is in a caller
    private record Visit(Step step, StepAddress at, Context context, boolean inherited) implements Work {
    }
}
