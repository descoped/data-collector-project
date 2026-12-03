package io.descoped.dc.samples.functions;

import io.descoped.dc.api.el.ExpressionFunctions;

/**
 * Registers {@link Signing} as {@code sign}, in this module's test resources, as a deployment registers its own
 * functions.
 */
public final class TestFunctions implements ExpressionFunctions {

    @Override
    public String name() {
        return "sign";
    }

    @Override
    public Object functions() {
        return new Signing();
    }

    /**
     * Functions a specification calls as {@code sign.*}.
     */
    public static final class Signing {
        public String hmac(String value) {
            return "signed:" + value;
        }
    }
}
