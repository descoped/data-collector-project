/**
 * The contracts of the plug-ins that the kit holds, beside those of data-collector-testutils
 * ({@code io.descoped.dc.test.contract}): those that read, print and check texts with dc, which a contract of
 * testutils cannot, since core's tests use testutils. {@link io.descoped.dc.testkit.contract.ConnectorGrammarContract}
 * holds a connector's words. A plug-in's test class extends the contract of its kind, gives what its hooks ask, and
 * passes; no test of a contract is skipped.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.contract;
