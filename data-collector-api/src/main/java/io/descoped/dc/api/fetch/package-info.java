/**
 * The service interface through which a deployment gives specifications fetchers of its own: a
 * {@link io.descoped.dc.api.fetch.FetcherProvider} says what its fetcher takes
 * ({@link io.descoped.dc.api.fetch.FetcherOption}) and checks it, and opens one
 * {@link io.descoped.dc.api.fetch.Fetcher} for each run, which is given each attempt of a request as a
 * {@link io.descoped.dc.api.fetch.FetchRequest} and gives back what it fetched,
 * {@link io.descoped.dc.api.fetch.Fetched}. {@link io.descoped.dc.api.fetch.FetchInfo} is what dc records of a fetch
 * in the manifest of what it stores. A request a fetcher makes of its own (a page's script) waits for dc's host
 * limiter through its {@link io.descoped.dc.api.fetch.FetcherContext#admit}: a
 * {@link io.descoped.dc.api.fetch.RequestAdmission} gives an {@link io.descoped.dc.api.fetch.AdmittedRequest}, or
 * refuses it ({@link io.descoped.dc.api.fetch.AdmissionRefusedException}). A fetcher whose provider offers sessions also opens a browser session for a
 * journey, {@link io.descoped.dc.api.fetch.Session}, from a {@link io.descoped.dc.api.fetch.SessionRequest}, which
 * takes the journey's steps one at a time: it waits for a {@link io.descoped.dc.api.fetch.SessionWait}, and types a
 * {@link io.descoped.dc.api.fetch.SecretInput} whose bytes stay off the Java heap. The built-in fetcher {@code http},
 * and the engine that calls the others, are in data-collector-core.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.fetch;
