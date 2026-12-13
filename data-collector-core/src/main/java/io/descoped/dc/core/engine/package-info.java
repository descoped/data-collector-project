/**
 * The engine: what the run of every feature shares, on plain values (the model, the compiled queries, the HTTP client,
 * the content store). One writer owns the stream ({@link io.descoped.dc.core.engine.StreamWriter}); everything that
 * runs at once runs in a structured task scope, on virtual threads ({@link io.descoped.dc.core.engine.TaskGroup}). The
 * records of the page topic, a feed's pages, a crawl's commits, a journey's steps and a walk's commits, are written by
 * one writer of their own ({@link io.descoped.dc.core.engine.PageTopic}), and a later run resumes from the last of them
 * ({@link io.descoped.dc.core.engine.TopicState}). Every request is sent by
 * {@link io.descoped.dc.core.engine.RequestSender}, which asks the logins for a session through
 * {@link io.descoped.dc.core.engine.LoginSessions}.
 * <p>
 * It names no feature: the run of each feature is in its own package ({@code api}, {@code crawl}, {@code journey},
 * {@code auth}, {@code connector}), a crawl, a journey and a connector's walk run as the start of their specification
 * ({@link io.descoped.dc.core.engine.StartRun}), and {@code ModelEngine}, in {@code executor}, puts a run together from
 * them all. Not exported.
 */
package io.descoped.dc.core.engine;
