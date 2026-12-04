package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Console;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.Argument;
import io.descoped.dc.dsl.syntax.Call;
import io.descoped.dc.dsl.syntax.Each;
import io.descoped.dc.dsl.syntax.ItemVariable;
import io.descoped.dc.dsl.syntax.Items;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Next;
import io.descoped.dc.dsl.syntax.Process;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StateEntry;
import io.descoped.dc.dsl.syntax.Step;
import io.descoped.dc.dsl.syntax.Store;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Steps. A step is at its address in the source map from its first word; the steps under an items or an each block
 * are at the block's address and their index there.
 */
final class StepReader {

    private static final String KEY = "key";
    private static final String SPLIT = "split";

    private final Reading reading;

    StepReader(Reading reading) {
        this.reading = reading;
    }

    /**
     * The steps, each at {@code parent.step("steps", i)}.
     *
     * @param parent the address of the function or the step that holds them
     */
    List<io.descoped.dc.api.model.Step> steps(List<Step> steps, StepAddress parent) {
        List<io.descoped.dc.api.model.Step> read = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            read.add(step(steps.get(i), parent.step(SourceMap.STEPS, i)));
        }
        return read;
    }

    private io.descoped.dc.api.model.Step step(Step step, StepAddress at) {
        reading.put(at, step.span());
        return switch (step) {
            case Call call -> call(call, at);
            case Items items -> items(items, at);
            case Each each -> new io.descoped.dc.api.model.Each(QueryReader.query(reading, each.query(),
                    at.part(SPLIT)), steps(each.steps(), at));
            case Store store -> store(store, at);
            case Next next -> next(next, at);
            case io.descoped.dc.dsl.syntax.Console _ -> new Console();
            case Process process -> process(process, at);
        };
    }

    io.descoped.dc.api.model.Call call(Call call, StepAddress at) {
        reading.put(at.part("target"), call.function().span());
        Map<String, io.descoped.dc.api.model.Query> arguments = new LinkedHashMap<>();
        Map<String, Span> seen = new HashMap<>();
        for (Argument argument : call.arguments()) {
            String name = argument.name().text();
            io.descoped.dc.api.model.Query query = QueryReader.query(reading, argument.query(),
                    at.part("arguments").key(name));
            if (reading.unique(seen, argument.name(), ModelCodes.DUPLICATE_ARGUMENT, "the argument")) {
                arguments.put(name, query);
            }
        }
        return new io.descoped.dc.api.model.Call(call.function().text(), arguments,
                names(call.require(), at.part("require")));
    }

    private io.descoped.dc.api.model.Items items(Items items, StepAddress at) {
        io.descoped.dc.api.model.Query split = QueryReader.query(reading, items.split(), at.part(SPLIT));
        io.descoped.dc.api.model.Query key = QueryReader.query(reading, items.key(), at.part(KEY));
        Map<String, io.descoped.dc.api.model.Query> variables = new LinkedHashMap<>();
        Map<String, Span> seen = new HashMap<>();
        for (ItemVariable variable : items.variables()) {
            String name = variable.name().text();
            io.descoped.dc.api.model.Query query = QueryReader.query(reading, variable.query(),
                    at.part("variables").key(name));
            if (reading.unique(seen, variable.name(), ModelCodes.DUPLICATE_ITEM_VARIABLE, "the item variable")) {
                variables.put(name, query);
            }
        }
        return new io.descoped.dc.api.model.Items(split, key, variables, steps(items.steps(), at));
    }

    // store name has the key Template(name); store "..." or store ${...} has that value
    private io.descoped.dc.api.model.Store store(Store store, StepAddress at) {
        Value key;
        if (store.name() != null) {
            key = new Template(store.name().text());
            reading.put(at.part(KEY), store.name().span());
        } else {
            key = ValueReader.value(reading, store.value());
            reading.put(at.part(KEY), store.value().span());
        }
        Map<String, Value> state = new LinkedHashMap<>();
        if (store.state() != null) {
            Map<String, Span> seen = new HashMap<>();
            for (StateEntry entry : store.state().entries()) {
                String name = reading.stringOrName(entry.name(), "the name of the state entry");
                reading.put(at.part("state").key(name), entry.value().span());
                Value value = ValueReader.value(reading, entry.value());
                if (reading.unique(seen, entry.name(), ModelCodes.DUPLICATE_STATE, "the state entry")) {
                    state.put(name, value);
                }
            }
        }
        return new io.descoped.dc.api.model.Store(key, state);
    }

    private io.descoped.dc.api.model.Next next(Next next, StepAddress at) {
        reading.put(at.part("name"), next.name().span());
        reading.unique(reading.nextNames(), next.name(), ModelCodes.DUPLICATE_NEXT, "the next value");
        return new io.descoped.dc.api.model.Next(next.name().text(),
                QueryReader.query(reading, next.query(), at.part("query")));
    }

    private ProcessStep process(Process process, StepAddress at) {
        reading.put(at.part("processor"), process.processor().span());
        String processor = ValueReader.name(reading, process.processor(), "the processor");
        return new ProcessStep(processor, names(process.yields(), at.part("yields")));
    }

    // the names of a list field, each at its index
    private List<String> names(List<Name> names, StepAddress field) {
        List<String> read = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            reading.put(field.index(i), names.get(i).span());
            read.add(names.get(i).text());
        }
        return read;
    }
}
