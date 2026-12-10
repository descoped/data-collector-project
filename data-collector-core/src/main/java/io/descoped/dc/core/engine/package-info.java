/**
 * The engine: it runs the model of a specification ({@code io.descoped.dc.api.model}) directly, for a worker.
 * <p>
 * It stands on plain values: the model, the compiled queries, the HTTP client, the content store. One
 * writer owns the stream ({@link io.descoped.dc.core.engine.StreamWriter}); everything that runs at once runs in a
 * structured task scope, on virtual threads ({@link io.descoped.dc.core.engine.TaskGroup}). The records of the page
 * topic, a feed's pages and a crawl's commits, are written by one writer of their own
 * ({@link io.descoped.dc.core.engine.PageTopic}), and a later run resumes from the last of them
 * ({@link io.descoped.dc.core.engine.TopicState}). Not exported.
 */
package io.descoped.dc.core.engine;
