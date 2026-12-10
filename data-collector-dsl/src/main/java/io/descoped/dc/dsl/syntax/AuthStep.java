package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.Next;
import io.descoped.dc.dsl.auth.Expires;


/**
 * A line of a request of a login after its request lines: what is read from its answer.
 */
public sealed interface AuthStep extends Statement permits Next, Expires {
}
