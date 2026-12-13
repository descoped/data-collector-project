package io.descoped.dc.core.api;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Carry;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.HiddenValues;

import java.util.ArrayList;
import java.util.List;

/**
 * The checks of a feed's carried values beside the checks on the model: a carried value is stored in the page topic,
 * so a carried parameter of the specification has no secret name and a default that reads no secret, setting or call
 * ({@link ModelCheckCodes#CARRY_SECRET}).
 */
public final class CarryChecks {

    private CarryChecks() {
    }

    /**
     * Checks the carried values of a model's feeds.
     *
     * @param model the model
     * @return the errors, feed by feed in the order of their carry lines
     */
    public static List<Diagnostic> check(Specification model) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Masking masking = Masking.defaults();
        for (Function function : model.functions().values()) {
            if (!(function instanceof Feed feed)) {
                continue;
            }
            for (int i = 0; i < feed.carry().size(); i++) {
                Carry carry = feed.carry().get(i);
                Value parameter = model.parameters().get(carry.name());
                if (parameter == null || carry.name().equals(feed.start().name())) {
                    continue;
                }
                StepAddress at = StepAddress.of(feed.id()).part("carry").index(i);
                if (masking.isSecret(carry.name())) {
                    diagnostics.add(error(at, "The feed " + feed.id() + " carries the parameter " + carry.name()
                            + ", whose name is secret: a carried value is stored in the page topic"));
                } else if (HiddenValues.readsHidden(model, parameter)) {
                    diagnostics.add(error(at, "The feed " + feed.id() + " carries the parameter " + carry.name()
                            + ", whose default reads a secret, a setting or a call: a carried value is stored in the"
                            + " page topic"));
                }
            }
        }
        return List.copyOf(diagnostics);
    }

    private static Diagnostic error(StepAddress at, String message) {
        return Diagnostic.error(ModelCheckCodes.CARRY_SECRET, at, "name", message);
    }
}
