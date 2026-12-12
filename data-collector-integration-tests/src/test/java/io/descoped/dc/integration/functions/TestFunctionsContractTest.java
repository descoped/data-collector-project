package io.descoped.dc.integration.functions;

import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.testkit.contract.FunctionProviderContract;

/*
 * The sample provider of functions, sign 1, holds to the contract of a provider of functions: sign.hmac gives its
 * value, and sign.fail fails every call with a message of its own, which holds no value it was given.
 */
class TestFunctionsContractTest extends FunctionProviderContract {

    @Override
    protected FunctionProvider provider() {
        return new TestFunctions();
    }

    @Override
    protected Call call(String function, String secret) {
        return switch (function) {
            case "hmac" -> Call.of(secret);
            case "fail" -> Call.failing(secret);
            default -> throw new IllegalArgumentException("sign 1 has no function " + function);
        };
    }
}
