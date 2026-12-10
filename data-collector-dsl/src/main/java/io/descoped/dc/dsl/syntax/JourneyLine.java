package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.journey.Click;
import io.descoped.dc.dsl.journey.GoTo;
import io.descoped.dc.dsl.journey.SelectOption;
import io.descoped.dc.dsl.journey.TypeSecret;
import io.descoped.dc.dsl.journey.WaitFor;


/**
 * A line of a journey before its steps on the page: its fetcher, or a step that runs in the browser.
 */
public sealed interface JourneyLine extends Statement permits FetchWith, GoTo, TypeSecret, Click, SelectOption,
        WaitFor {
}
