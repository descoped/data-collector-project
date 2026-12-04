/**
 * The engine that runs the model of a specification ({@code io.descoped.dc.api.model}) directly, behind the
 * development switch {@code dc.engine}: a worker built from a model runs on it when the switch is {@code model}.
 * <p>
 * It stands on plain values: the model, the compiled expressions and queries, the HTTP client, the content store. One
 * writer owns the stream ({@link io.descoped.dc.core.engine.StreamWriter}); everything that runs at once runs in a
 * structured task scope, on virtual threads ({@link io.descoped.dc.core.engine.TaskGroup}). Not exported.
 */
package io.descoped.dc.core.engine;
