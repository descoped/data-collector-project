package io.descoped.dc.dsl.syntax;

/**
 * A line of a journey before its steps on the page: its fetcher, or a step that runs in the browser.
 */
public sealed interface JourneyLine extends Statement permits FetchWith, GoTo, TypeSecret, Click, SelectOption,
        WaitFor {
}
