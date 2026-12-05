package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Checks whether the records of a model of a specification ({@link io.descoped.dc.api.model}) fit together, as far as
 * the model's structure alone decides it: no expression is parsed and no query is compiled.
 * <p>
 * Each finding is a {@link Diagnostic} with a code of {@link ModelCheckCodes}. It is an error when a specification
 * that has it cannot do what it says, and a warning when it is legal and probably a mistake:
 * <ul>
 *   <li>errors: the start is not one of the functions; a call names a function the specification does not have;
 *       functions call each other in a cycle; a body is signed by an identity the specification does not have; a
 *       request or a feed names a login the specification does not have; a function has more than one items step
 *       directly in it; an items step is inside items or each, directly or through calls; the next value of a feed
 *       has another name than its paging value; a call path reaches a store step outside any items step; json-items
 *       or xml-items is not the split of an items step directly in a request or a feed; a header has a name that is
 *       not a token of HTTP; the model is larger than the checks follow;</li>
 *   <li>warnings: no call path from the start function reaches a function, so it never runs; two headers of one
 *       request, or of the specification, have names that differ only in upper and lower case.</li>
 * </ul>
 * An address is in the model's terms, as the source map of a text reads it: a function's id, then the index path of
 * the step through the {@code steps} of the function and of the items and each steps it is in; a part of a feed is
 * under its {@code start}, {@code next} or {@code stop}. A finding that depends on the call path (a cycle, a store outside items, an items
 * step inside items through a call) has the address from the start function, through each call on the path; each
 * other finding has the address in its function alone, and is found in every function, reached or not. The field is
 * the model record's component at fault, or {@code null} for the whole step. A finding about the whole specification
 * has no address. The parts of a login are addressed from the login ({@link StepAddress#login(String)}), and its
 * requests are checked as a request is: their headers, the identity of a signed body, and where json-items and
 * xml-items stand. A message names ids and names only, never the text of a template, an expression or a query.
 * <p>
 * The checks are a pure function of the model and never throw for a model the records allow. They are bounded: a
 * cycle is reported once and not followed, a step that a call path reaches wrongly is reported once, at the first
 * call path that reaches it so, and the checks follow at most {@value #MAX_STEPS} steps along the call paths and
 * addresses at most {@value #MAX_DEPTH} segments deep; past either, the model is too large
 * ({@link ModelCheckCodes#TOO_LARGE}), and whether a function is reached is not reported.
 */
public final class ModelChecks {

    /**
     * The most steps the checks visit along the call paths: a function is followed at every place that calls it.
     */
    public static final int MAX_STEPS = 100_000;

    /**
     * The most segments the address of a step the checks visit may have: the functions on its call path and the
     * steps it is inside.
     */
    public static final int MAX_DEPTH = 1_000;

    static final String TOO_DEEP = "The checks follow addresses at most " + MAX_DEPTH
            + " segments deep, and the specification nests its steps or its calls deeper";

    private ModelChecks() {
    }

    /**
     * Checks a model.
     *
     * @param model the model
     * @return the errors and warnings, by address: the findings about the whole specification first; empty when the
     * records fit together
     * @throws NullPointerException if the model is {@code null}
     */
    public static List<Diagnostic> check(Specification model) {
        Objects.requireNonNull(model, "model");
        CheckFindings findings = new CheckFindings();
        Set<String> identityIds = model.identities().stream().map(JwtIdentity::id).collect(Collectors.toSet());
        Set<String> loginIds = model.logins().stream().map(Login::id).collect(Collectors.toSet());
        FunctionShape shape = new FunctionShape(model.functions().keySet(), identityIds, loginIds, findings);
        shape.headers(model.headers(), null, "the specification");
        model.logins().forEach(shape::check);
        model.functions().values().forEach(shape::check);
        Function start = model.functions().get(model.start());
        if (start == null) {
            findings.error(ModelCheckCodes.NO_START_FUNCTION, null, "start",
                    "The specification starts at the function " + model.start() + ", which it does not have");
            return findings.sorted();
        }
        Set<String> reached = CallPaths.follow(model.functions(), start, findings);
        if (!findings.isTooLarge()) {
            for (String id : model.functions().keySet()) {
                if (!reached.contains(id)) {
                    findings.warning(ModelCheckCodes.UNREACHABLE_FUNCTION, StepAddress.of(id), null, "No call path"
                            + " from the start function " + start.id() + " reaches the function " + id
                            + ", so it never runs");
                }
            }
        }
        return findings.sorted();
    }
}
