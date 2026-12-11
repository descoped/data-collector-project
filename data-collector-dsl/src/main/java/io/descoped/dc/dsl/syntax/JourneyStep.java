package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.Next;
import io.descoped.dc.dsl.journey.AnswerWait;


/**
 * A line of a request of a journey after its request lines: a value read from its answer, or what its answer is
 * waited for.
 */
public sealed interface JourneyStep extends Statement permits Next, AnswerWait {
}
