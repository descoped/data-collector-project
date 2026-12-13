/**
 * The run of the language's {@code api} feature, which every other feature builds on: the functions of a
 * specification and their steps ({@link io.descoped.dc.core.api.Functions}), a feed's pages
 * ({@link io.descoped.dc.core.api.FeedLoop}), the items of a page, run at once
 * ({@link io.descoped.dc.core.api.ItemFanOut}), the frame of a call ({@link io.descoped.dc.core.api.Frame}), a
 * feed's {@code stop when}, {@code process} and {@code restart when status}, and the check of what a feed carries
 * ({@link io.descoped.dc.core.api.CarryChecks}), which the compile calls. A crawl, a journey and a connector's walk
 * run as the start of their specification through {@link io.descoped.dc.core.engine.StartRun}. It takes from
 * {@code engine} (the stream, the requests, the listings); only {@code ModelEngine}, which puts a run together in
 * {@code executor}, and the journey by requests, which runs api's steps, name it. Not exported.
 */
package io.descoped.dc.core.api;
