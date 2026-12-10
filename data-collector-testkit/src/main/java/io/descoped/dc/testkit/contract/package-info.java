/**
 * The contracts of a connector, which read, print, check and run texts with dc:
 * {@link io.descoped.dc.testkit.contract.ConnectorGrammarContract} holds a connector's words, and
 * {@link io.descoped.dc.testkit.contract.ConnectorContract} its walks. The contracts of the other kinds of plug-in,
 * which run no specification, are in this package too, in data-collector-testkit-base. A plug-in's test class extends
 * the contract of its kind, gives what its hooks ask, and passes; no test of a contract is skipped.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.contract;
