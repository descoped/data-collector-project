/**
 * The records of the words of the {@code journey} feature: the journey, which prepares what {@code api} reads, and how
 * it walks: in a browser, with the steps it takes there (go to a page, type a secret, click, select an option, wait
 * for something), or by requests, each perhaps sent again until its answer says so. A journey builds on {@code api}:
 * its fetcher is {@link io.descoped.dc.api.model.api.Fetch}, its requests are sent as
 * {@link io.descoped.dc.api.model.api.Request}s are, and its steps on the page or the answer it ends on are the steps
 * of {@code api}.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.model.journey;
