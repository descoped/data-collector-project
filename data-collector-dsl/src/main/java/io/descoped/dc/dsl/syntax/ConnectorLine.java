package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.connector.WordLine;

/**
 * A line of a block of a connector: a line of one of its words, or the {@code auth} line it takes from {@code auth}.
 */
public sealed interface ConnectorLine extends Statement permits WordLine, RequestAuth {
}
