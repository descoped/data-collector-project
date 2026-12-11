package io.descoped.dc.api.model.journey;

/**
 * A step of a journey that runs in its browser session ({@link InBrowser}): it opens a URL ({@link GoTo}), types a
 * secret into a field ({@link TypeSecret}), clicks an element ({@link Click}), chooses an option
 * ({@link SelectOption}) or waits for the page ({@link WaitFor}). A selector is a query of {@code css}, which the
 * browser evaluates; the first element it matches is the one a step acts on.
 */
public sealed interface BrowserStep permits GoTo, TypeSecret, Click, SelectOption, WaitFor {

    /**
     * The step's kind, the name a message shows for it.
     *
     * @return the kind
     */
    String kind();
}
