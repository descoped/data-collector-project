/**
 * The fetcher {@code browser}: {@link io.descoped.dc.fetcher.browser.BrowserFetcherProvider} opens a fetcher for each
 * run, which renders each page in a fresh browser of a slot of the pool, holds every request the page makes to dc's
 * rules, and gives the rendered HTML as the document; with {@code engine = 'chromium'} it opens the browser session of a
 * journey in a Chromium of its own ({@code ChromiumSession}). Not exported.
 */
package io.descoped.dc.fetcher.browser;
