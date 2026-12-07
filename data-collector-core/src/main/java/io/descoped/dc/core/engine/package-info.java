/**
 * The engine: it runs the model of a specification ({@code io.descoped.dc.api.model}) directly, for a worker.
 * <p>
 * It stands on plain values: the model, the compiled queries, the HTTP client, the content store. One
 * writer owns the stream ({@link io.descoped.dc.core.engine.StreamWriter}); everything that runs at once runs in a
 * structured task scope, on virtual threads ({@link io.descoped.dc.core.engine.TaskGroup}). A feed keeps each complete
 * page under its {@link io.descoped.dc.core.engine.PageMark}, from which a later run resumes
 * ({@link io.descoped.dc.core.engine.CommittedPositions}). Not exported.
 */
package io.descoped.dc.core.engine;
