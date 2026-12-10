package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.FetchOption;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.Span;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A <code>fetch with fetcher(name = value, ...)</code> line: a {@link Fetch}, each option read as an argument of a
 * call is ({@link ValueReader#argument}), a name alone a {@link Reference} to the same name. Two options of one name are
 * a mistake ({@link ModelCodes#DUPLICATE_ARGUMENT}); the first is kept. The line is at {@code .part("fetch")} of its
 * request in the source map, and each option at {@code .part("fetch").part("options").key(name)}.
 */
public final class FetchReader {

    private FetchReader() {
    }

    /**
     * Reads a fetch.
     *
     * @param reading the reading
     * @param fetch   the line
     * @param place   the key of the line in the source map
     * @return the fetch
     */
    public static Fetch read(Reading reading, FetchWith fetch, StepAddress place) {
        reading.put(place, fetch.span());
        Map<String, FunctionArgument> values = new LinkedHashMap<>();
        Map<String, Span> seen = new HashMap<>();
        for (FetchOption option : fetch.options()) {
            String name = option.name().text();
            if (reading.unique(seen, option.name(), ModelCodes.DUPLICATE_ARGUMENT, "the option")) {
                reading.put(place.part("options").key(name), option.span());
                values.put(name, option.value() == null ? new Reference(name)
                        : ValueReader.argument(reading, option.value()));
            }
        }
        return new Fetch(fetch.fetcher().text(), values);
    }
}
