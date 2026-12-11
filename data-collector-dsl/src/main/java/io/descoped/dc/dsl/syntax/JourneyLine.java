package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.api.Restart;
import io.descoped.dc.dsl.journey.Click;
import io.descoped.dc.dsl.journey.GoTo;
import io.descoped.dc.dsl.journey.JourneyRequest;
import io.descoped.dc.dsl.journey.SelectOption;
import io.descoped.dc.dsl.journey.TypeSecret;
import io.descoped.dc.dsl.journey.WaitFor;


/**
 * A line of a journey before its steps on the page or the answer: its fetcher, a step that runs in the browser, or a
 * request or the restart line of a journey by requests.
 */
public sealed interface JourneyLine extends Statement permits FetchWith, GoTo, TypeSecret, Click, SelectOption,
        WaitFor, JourneyRequest, Restart {
}
