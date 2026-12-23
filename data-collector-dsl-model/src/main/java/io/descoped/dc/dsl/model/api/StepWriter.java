package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.api.Argument;
import io.descoped.dc.dsl.api.ItemVariable;
import io.descoped.dc.dsl.api.Process;
import io.descoped.dc.dsl.api.State;
import io.descoped.dc.dsl.api.StateEntry;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Tokens;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Steps, the mirror of {@link StepReader}, each at its address as the places of the text name it: a step is
 * {@code parent.step("steps", i)}. A store whose key is a template that is a name is <code>store name</code>, which
 * reads back to the same template; an empty state is no <code>with</code>, and an entry of a state is named with a
 * word, or with a string when its name is not a name of the language. Items and each blocks nest at most as deep as
 * the parser reads.
 */
public final class StepWriter {

    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String STATE = "state";

    private final Printing printing;

    public StepWriter(Printing printing) {
        this.printing = printing;
    }

    /**
     * The steps, each at {@code parent.step("steps", i)}.
     *
     * @param parent the address of the function or the step that holds them
     * @param depth  the items and each blocks the steps are in
     */
    public List<io.descoped.dc.dsl.api.Step> steps(List<Step> steps, StepAddress parent, int depth) {
        List<io.descoped.dc.dsl.api.Step> written = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            written.add(step(steps.get(i), parent.step(STEPS, i), depth));
        }
        return written;
    }

    private io.descoped.dc.dsl.api.Step step(Step step, StepAddress at, int depth) {
        return switch (step) {
            case Call call -> call(call, at);
            case Items items -> items(items, at, depth);
            case Each each -> each(each, at, depth);
            case StoreStep store -> store(store, at);
            case ProcessStep(var processor, var yields) -> new Process(Printing.NO_SPAN, printing.trivia(at),
                    ValueWriter.plain(printing, processor, at, "processor", "the processor"),
                    printing.names(yields, at, "yields", "the variable the processor yields"));
        };
    }

    io.descoped.dc.dsl.api.Call call(Call call, StepAddress at) {
        Name target = printing.name(call.target(), at, "target", "the function called");
        List<Argument> arguments = new ArrayList<>(call.arguments().size());
        // an argument that gives the value of the same name is that name alone
        call.arguments().forEach((name, query) -> arguments.add(new Argument(Printing.NO_SPAN,
                printing.name(name, at, "arguments", "the argument"),
                query instanceof Reference(var read) && read.equals(name) ? null
                        : QueryWriter.query(printing, query, at.part("arguments").key(name)))));
        return new io.descoped.dc.dsl.api.Call(Printing.NO_SPAN, printing.trivia(at), target, arguments);
    }

    private io.descoped.dc.dsl.api.Items items(Items items, StepAddress at, int depth) {
        io.descoped.dc.dsl.api.Query split = QueryWriter.query(printing, items.split(), at.part(SPLIT));
        io.descoped.dc.dsl.api.Query key = QueryWriter.query(printing, items.key(), at.part("key"));
        List<ItemVariable> variables = new ArrayList<>(items.variables().size());
        for (Map.Entry<String, Query> variable : items.variables().entrySet()) {
            variables.add(new ItemVariable(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    printing.name(variable.getKey(), at, "variables", "the item variable"),
                    QueryWriter.query(printing, variable.getValue(), at.part("variables").key(variable.getKey()))));
        }
        return new io.descoped.dc.dsl.api.Items(Printing.NO_SPAN, printing.trivia(at), split, key, variables,
                nested(items.steps(), at, depth), Leading.NONE);
    }

    private io.descoped.dc.dsl.api.Each each(Each each, StepAddress at, int depth) {
        return new io.descoped.dc.dsl.api.Each(Printing.NO_SPAN, printing.trivia(at),
                QueryWriter.query(printing, each.split(), at.part(SPLIT)), nested(each.steps(), at, depth),
                Leading.NONE);
    }

    // the steps of an items or each block one level deeper; none past the deepest level the parser reads
    private List<io.descoped.dc.dsl.api.Step> nested(List<Step> steps, StepAddress at, int depth) {
        if (depth == SpecificationParser.MAX_NESTING) {
            printing.report(PrintCodes.TOO_DEEP, at, null, "items and each blocks nest deeper than "
                    + SpecificationParser.MAX_NESTING + " here; a specification allows at most "
                    + SpecificationParser.MAX_NESTING + " in one another");
            return List.of();
        }
        return steps(steps, at, depth + 1);
    }

    private io.descoped.dc.dsl.api.Store store(StoreStep store, StepAddress at) {
        Name name = null;
        io.descoped.dc.dsl.syntax.Value value = null;
        // a key that is a name is written as one, but true and false, which the text reads as booleans
        if (store.key() instanceof Template(var text) && Tokens.isName(text)
                && !"true".equals(text) && !"false".equals(text)) {
            name = new Name(Printing.NO_SPAN, text);
        } else {
            value = ValueWriter.value(printing, store.key(), at, "key", "the key of the store");
        }
        State state = null;
        if (!store.state().isEmpty()) {
            List<StateEntry> entries = new ArrayList<>(store.state().size());
            for (Map.Entry<String, Value> entry : store.state().entrySet()) {
                entries.add(new StateEntry(Printing.NO_SPAN, Printing.NO_TRIVIA,
                        printing.stringOrName(entry.getKey(), at, STATE, "the state entry"),
                        ValueWriter.value(printing, entry.getValue(), at, STATE,
                                Printing.named("state entry", entry.getKey()))));
            }
            state = new State(Printing.NO_SPAN, entries, Leading.NONE);
        }
        return new io.descoped.dc.dsl.api.Store(Printing.NO_SPAN, printing.trivia(at), name, value, state);
    }

}
