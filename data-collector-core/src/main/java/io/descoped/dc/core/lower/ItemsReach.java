package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The functions that run inside items: those a call inside an {@code Items} calls, and every function they call in
 * turn. A store in such a function stores for the item that called it.
 */
final class ItemsReach {

    private ItemsReach() {
    }

    /**
     * The ids of the functions that run inside items.
     *
     * @param model the model
     * @return the ids
     */
    static Set<String> of(Specification model) {
        Map<String, Function> functions = model.functions();
        Deque<String> pending = new ArrayDeque<>();
        for (Function function : functions.values()) {
            if (function instanceof Request request) {
                targets(request.steps(), false, pending);
            }
        }
        Set<String> reached = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            String id = pending.pop();
            Function function = functions.get(id);
            if (reached.add(id) && function != null) {
                switch (function) {
                    case Request request -> targets(request.steps(), true, pending);
                    case Paginate paginate -> pending.push(paginate.page().target());
                }
            }
        }
        return reached;
    }

    // the targets of the calls in steps that run inside items: all of them inside, and those under an Items outside
    private static void targets(List<Step> steps, boolean inside, Deque<String> into) {
        for (Step step : steps) {
            switch (step) {
                case Call call when inside -> into.push(call.target());
                case Items items -> targets(items.steps(), true, into);
                case Each each -> targets(each.steps(), inside, into);
                default -> {
                    // no call under it
                }
            }
        }
    }
}
