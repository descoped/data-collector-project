/**
 * The checks of a model of a specification:
 * {@link io.descoped.dc.api.plan.ModelChecks#check(io.descoped.dc.api.model.Specification)} checks whether the records
 * of a model fit together, with the codes of {@link io.descoped.dc.api.plan.ModelCheckCodes}; the address of a step or
 * a part of the model ({@link io.descoped.dc.api.plan.StepAddress}), the diagnostics of a check
 * ({@link io.descoped.dc.api.plan.Diagnostic}) and the refusal of a specification that has an error
 * ({@link io.descoped.dc.api.plan.PlanException}), and the origin of a URL ({@link io.descoped.dc.api.plan.Origin}).
 * <p>
 * Not stable: for tools; may change in a minor.
 */
package io.descoped.dc.api.plan;
