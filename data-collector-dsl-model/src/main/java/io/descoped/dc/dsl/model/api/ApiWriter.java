package io.descoped.dc.dsl.model.api;

import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.dsl.api.Method;

/** The small writings of api's words that another feature writes too: a method and a comparison. */
public final class ApiWriter {

    private ApiWriter() {
    }

    /**
     * The written method of a model's.
     *
     * @param method the model's method
     * @return the written method
     */
    public static Method method(io.descoped.dc.api.model.api.Method method) {
        return switch (method) {
            case GET -> Method.GET;
            case POST -> Method.POST;
            case PUT -> Method.PUT;
            case DELETE -> Method.DELETE;
        };
    }

    /**
     * The written comparison of a model's.
     *
     * @param comparison the model's comparison
     * @return the written comparison
     */
    public static io.descoped.dc.dsl.api.Comparison comparison(Comparison comparison) {
        return switch (comparison) {
            case EQUAL -> io.descoped.dc.dsl.api.Comparison.EQUAL;
            case NOT_EQUAL -> io.descoped.dc.dsl.api.Comparison.NOT_EQUAL;
            case LESS -> io.descoped.dc.dsl.api.Comparison.LESS;
            case LESS_OR_EQUAL -> io.descoped.dc.dsl.api.Comparison.LESS_OR_EQUAL;
            case GREATER -> io.descoped.dc.dsl.api.Comparison.GREATER;
            case GREATER_OR_EQUAL -> io.descoped.dc.dsl.api.Comparison.GREATER_OR_EQUAL;
        };
    }
}
