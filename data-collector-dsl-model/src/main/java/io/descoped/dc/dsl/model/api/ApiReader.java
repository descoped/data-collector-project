package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.model.core.Reading;

/**
 * The small readings of api's words that another feature reads too: a method, a comparison and the {@code add} of a
 * next.
 */
public final class ApiReader {

    private ApiReader() {
    }

    /**
     * The whole number a next adds to its query's value: {@code + n} is {@code n}, {@code - n} is {@code -n}, none is
     * {@code 0}. Its place is the next's {@code add}.
     *
     * @param reading the reading
     * @param next    the written next
     * @param at      the place of the next
     * @return the number
     */
    public static long add(Reading reading, io.descoped.dc.dsl.api.Next next, StepAddress at) {
        if (next.offset() == null) {
            return 0;
        }
        reading.put(at.part("add"), next.offset().span());
        long amount = next.offset().amount().value();
        return next.offset().minus() ? -amount : amount;
    }

    /**
     * The model's method of a written one.
     *
     * @param method the written method
     * @return the model's method
     */
    public static io.descoped.dc.api.model.api.Method method(io.descoped.dc.dsl.api.Method method) {
        return switch (method) {
            case GET -> io.descoped.dc.api.model.api.Method.GET;
            case POST -> io.descoped.dc.api.model.api.Method.POST;
            case PUT -> io.descoped.dc.api.model.api.Method.PUT;
            case DELETE -> io.descoped.dc.api.model.api.Method.DELETE;
        };
    }

    /**
     * The model's comparison of a written one.
     *
     * @param comparison the written comparison
     * @return the model's comparison
     */
    public static Comparison comparison(io.descoped.dc.dsl.api.Comparison comparison) {
        return switch (comparison) {
            case EQUAL -> Comparison.EQUAL;
            case NOT_EQUAL -> Comparison.NOT_EQUAL;
            case LESS -> Comparison.LESS;
            case LESS_OR_EQUAL -> Comparison.LESS_OR_EQUAL;
            case GREATER -> Comparison.GREATER;
            case GREATER_OR_EQUAL -> Comparison.GREATER_OR_EQUAL;
        };
    }
}
