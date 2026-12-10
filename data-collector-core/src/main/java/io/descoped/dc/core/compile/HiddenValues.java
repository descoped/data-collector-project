package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.value.Values;

import java.util.HashSet;
import java.util.Set;

/**
 * What the checks of the features that write their values to where no secret goes share: whether a value reads a
 * secret, a setting or a call. A crawl writes its URLs to the stream and a journey gives its to a browser.
 */
public final class HiddenValues {

    private HiddenValues() {
    }

    /**
     * Whether a value reads a secret, a setting or a call: directly, through a parameter, or, when it starts with
     * {@code /}, through the source's URL. A crawl and a journey give their URLs to where no secret goes.
     *
     * @param model the model, whose parameters and source the value may read
     * @param value the value
     * @return {@code true} when it reads one
     */
    public static boolean readsHidden(Specification model, Value value) {
        if (reads(model, value, new HashSet<>())) {
            return true;
        }
        return value instanceof Template(var text) && text.startsWith("/") && model.source() != null
                && reads(model, model.source().url(), new HashSet<>());
    }

    private static boolean reads(Specification model, Value value, Set<String> seen) {
        if (Values.readsSecret(value) || Values.readsSetting(value) || !Values.calls(value).isEmpty()) {
            return true;
        }
        for (String name : Values.names(value)) {
            Value parameter = model.parameters().get(name);
            if (parameter != null && seen.add(name) && reads(model, parameter, seen)) {
                return true;
            }
        }
        return false;
    }
}
