package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Console;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.Tokens;
import io.descoped.dc.dsl.syntax.Argument;
import io.descoped.dc.dsl.syntax.ItemVariable;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Process;
import io.descoped.dc.dsl.syntax.State;
import io.descoped.dc.dsl.syntax.StateEntry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Steps, the mirror of {@link StepReader}, each at its address as the source map names it: a step is
 * {@code parent.step("steps", i)}, and the call of a paginate {@code .step("page", 0)}. A store whose key is a
 * template that is a name is <code>store name</code>, which reads back to the same template; an empty state is no
 * <code>with</code>. The names of the <code>next</code> steps of one function are its own, as the reader takes them,
 * and items and each blocks nest at most as deep as the parser reads.
 */
final class StepWriter {

    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String NAME = "name";
    private static final String STATE = "state";
    // the words that start a function, also where a block's line is expected
    private static final Set<String> FUNCTION_WORDS = Set.of("get", "post", "put", "delete", "paginate");

    private final Printing printing;
    private final Set<String> nextNames = new HashSet<>();
    private final String function;

    // function: the id of the function whose steps these are, for the messages
    StepWriter(Printing printing, String function) {
        this.printing = printing;
        this.function = function;
    }

    /**
     * The steps, each at {@code parent.step("steps", i)}.
     *
     * @param parent the address of the function or the step that holds them
     * @param depth  the items and each blocks the steps are in
     */
    List<io.descoped.dc.dsl.syntax.Step> steps(List<Step> steps, StepAddress parent, int depth) {
        List<io.descoped.dc.dsl.syntax.Step> written = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            written.add(step(steps.get(i), parent.step(STEPS, i), depth));
        }
        return written;
    }

    private io.descoped.dc.dsl.syntax.Step step(Step step, StepAddress at, int depth) {
        return switch (step) {
            case Call call -> call(call, at);
            case Items items -> items(items, at, depth);
            case Each each -> each(each, at, depth);
            case Store store -> store(store, at);
            case Next next -> next(next, at);
            case Console _ -> new io.descoped.dc.dsl.syntax.Console(Printing.NO_SPAN, Printing.NO_TRIVIA);
            case ProcessStep process -> new Process(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    ValueWriter.plain(printing, process.processor(), at, "processor", "the processor"),
                    printing.names(process.yields(), at, "yields", "the variable the processor yields"));
        };
    }

    io.descoped.dc.dsl.syntax.Call call(Call call, StepAddress at) {
        Name target = printing.name(call.target(), at, "target", "the function called");
        List<Argument> arguments = new ArrayList<>(call.arguments().size());
        call.arguments().forEach((name, query) -> arguments.add(new Argument(Printing.NO_SPAN,
                printing.name(name, at, "arguments", "the argument"),
                QueryWriter.query(printing, query, at.part("arguments").key(name)))));
        return new io.descoped.dc.dsl.syntax.Call(Printing.NO_SPAN, Printing.NO_TRIVIA, target, arguments,
                printing.names(call.require(), at, "require", "the variable the call requires"));
    }

    private io.descoped.dc.dsl.syntax.Items items(Items items, StepAddress at, int depth) {
        io.descoped.dc.dsl.syntax.Query split = QueryWriter.query(printing, items.split(), at.part(SPLIT));
        io.descoped.dc.dsl.syntax.Query key = QueryWriter.query(printing, items.key(), at.part("key"));
        List<ItemVariable> variables = new ArrayList<>(items.variables().size());
        for (Map.Entry<String, Query> variable : items.variables().entrySet()) {
            variables.add(new ItemVariable(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    printing.name(variable.getKey(), at, "variables", "the item variable"),
                    QueryWriter.query(printing, variable.getValue(), at.part("variables").key(variable.getKey()))));
        }
        return new io.descoped.dc.dsl.syntax.Items(Printing.NO_SPAN, Printing.NO_TRIVIA, split, key, variables,
                nested(items.steps(), at, depth), Leading.NONE);
    }

    private io.descoped.dc.dsl.syntax.Each each(Each each, StepAddress at, int depth) {
        return new io.descoped.dc.dsl.syntax.Each(Printing.NO_SPAN, Printing.NO_TRIVIA,
                QueryWriter.query(printing, each.split(), at.part(SPLIT)), nested(each.steps(), at, depth),
                Leading.NONE);
    }

    // the steps of an items or each block one level deeper; none past the deepest level the parser reads
    private List<io.descoped.dc.dsl.syntax.Step> nested(List<Step> steps, StepAddress at, int depth) {
        if (depth == SpecificationParser.MAX_NESTING) {
            printing.report(PrintCodes.TOO_DEEP, at, null, "items and each blocks nest deeper than "
                    + SpecificationParser.MAX_NESTING + " here; the text holds at most "
                    + SpecificationParser.MAX_NESTING + " in one another");
            return List.of();
        }
        return steps(steps, at, depth + 1);
    }

    private io.descoped.dc.dsl.syntax.Store store(Store store, StepAddress at) {
        Name name = null;
        io.descoped.dc.dsl.syntax.Value value = null;
        if (store.key() instanceof Template template && Tokens.isName(template.text())) {
            name = new Name(Printing.NO_SPAN, template.text());
        } else {
            value = ValueWriter.value(printing, store.key(), at, "key", "the key of the store");
        }
        State state = null;
        if (!store.state().isEmpty()) {
            List<StateEntry> entries = new ArrayList<>(store.state().size());
            for (Map.Entry<String, Value> entry : store.state().entrySet()) {
                entries.add(new StateEntry(Printing.NO_SPAN, Printing.NO_TRIVIA, stateName(entry.getKey(), at),
                        ValueWriter.value(printing, entry.getValue(), at, STATE,
                                Printing.named("state entry", entry.getKey()))));
            }
            state = new State(Printing.NO_SPAN, entries, Leading.NONE);
        }
        return new io.descoped.dc.dsl.syntax.Store(Printing.NO_SPAN, Printing.NO_TRIVIA, name, value, state);
    }

    // an entry of a with block is the one line that starts with a name, and a function word first on a line inside a
    // block ends the block
    private Name stateName(String name, StepAddress at) {
        if (FUNCTION_WORDS.contains(name)) {
            printing.report(PrintCodes.NOT_A_NAME, at, STATE, Printing.named("state entry", name)
                    + " cannot be written: an entry starts its line, and get, post, put, delete and paginate at the"
                    + " start of a line start a function");
            return Printing.STAND_IN_NAME;
        }
        return printing.name(name, at, STATE, "the state entry");
    }

    private io.descoped.dc.dsl.syntax.Next next(Next next, StepAddress at) {
        Name name = printing.name(next.name(), at, NAME, "the next value");
        if (!nextNames.add(next.name())) {
            printing.report(PrintCodes.DUPLICATE_NEXT, at, NAME, Printing.named("next value", next.name())
                    + " is given twice in " + Printing.named("function", function)
                    + "; the text reads the next values of a function by name");
        }
        return new io.descoped.dc.dsl.syntax.Next(Printing.NO_SPAN, Printing.NO_TRIVIA, name,
                QueryWriter.query(printing, next.query(), at.part("query")));
    }
}
