/**
 * The text of a specification read into the model, and the model printed as text.
 * {@link io.descoped.dc.dsl.model.SpecificationReader} gives a {@link io.descoped.dc.dsl.model.ReadResult} with the
 * model ({@code io.descoped.dc.api.model}), the diagnostics ({@code io.descoped.dc.api.plan.Diagnostic}, with the
 * codes of {@link io.descoped.dc.dsl.model.ModelCodes} and of the parser) and a
 * {@link io.descoped.dc.dsl.model.TextPlaces}, which gives the place in the text of each function, step and field of
 * the model. {@link io.descoped.dc.dsl.model.SpecificationPrinter} gives a {@link io.descoped.dc.dsl.model.PrintResult}
 * with the text of a model, which reads back as the same model, or the diagnostics, with the codes of
 * {@link io.descoped.dc.dsl.model.PrintCodes}, of what the text cannot say.
 */
package io.descoped.dc.dsl.model;
