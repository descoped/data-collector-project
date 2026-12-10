package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.dsl.api.SignedBy;
import io.descoped.dc.dsl.api.SignerArgument;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.Span;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A <code>signed by provider.signer(name = argument, ...)</code> line: a {@link Signer}, each argument read as an
 * argument of a call is ({@link ValueReader#argument}), a name alone a {@link Reference} to the same name. Two
 * arguments of one name are a mistake ({@link ModelCodes#DUPLICATE_ARGUMENT}); the first is kept. The line is at its
 * place in the source map, and each argument at {@code arguments[name]} under it.
 */
public final class SignerReader {

    private SignerReader() {
    }

    /**
     * Reads a signer.
     *
     * @param reading   the reading
     * @param signed    the line
     * @param place     the key of the line in the source map
     * @param arguments the key of an argument by its name
     * @return the signer
     */
    public static Signer read(Reading reading, SignedBy signed, Object place,
                       java.util.function.Function<String, Object> arguments) {
        reading.put(place, signed.span());
        Map<String, FunctionArgument> values = new LinkedHashMap<>();
        Map<String, Span> seen = new HashMap<>();
        for (SignerArgument argument : signed.arguments()) {
            String name = argument.name().text();
            if (reading.unique(seen, argument.name(), ModelCodes.DUPLICATE_ARGUMENT, "the argument")) {
                reading.put(arguments.apply(name), argument.span());
                values.put(name, argument.value() == null ? new Reference(name)
                        : ValueReader.argument(reading, argument.value()));
            }
        }
        return new Signer(signed.provider().text(), signed.signer().text(), values);
    }
}
