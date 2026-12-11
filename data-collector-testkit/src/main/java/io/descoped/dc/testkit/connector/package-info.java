/**
 * The contracts of a connector, which read, print, check and run texts with dc:
 * {@link io.descoped.dc.testkit.connector.ConnectorGrammarContract} holds a connector's words and its documents, and
 * {@link io.descoped.dc.testkit.connector.ConnectorContract} its walks. The contracts of the other kinds of plug-in,
 * which run no specification, are in {@code io.descoped.dc.testkit.contract} of data-collector-testkit-base. A
 * connector's test class extends each, gives what its hooks ask, and passes; no test of a contract is skipped.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.connector;
