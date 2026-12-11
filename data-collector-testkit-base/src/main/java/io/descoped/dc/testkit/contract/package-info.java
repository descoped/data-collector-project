/**
 * The contracts of the plug-ins: what every plug-in of a kind does the same way, as a caller of dc sees it. A
 * plug-in's test class extends the contract of its kind, gives what its hooks ask, and passes; no test of a contract
 * is skipped, and a plug-in that cannot meet a point says so through the contract's hook. This module holds the
 * contracts that run no specification ({@link io.descoped.dc.testkit.contract.FetcherContract},
 * {@link io.descoped.dc.testkit.contract.QueryLanguageContract},
 * {@link io.descoped.dc.testkit.contract.FunctionProviderContract},
 * {@link io.descoped.dc.testkit.contract.SignerProviderContract},
 * {@link io.descoped.dc.testkit.contract.EngineObserverContract},
 * {@link io.descoped.dc.testkit.contract.ContentStoreContract} and
 * {@link io.descoped.dc.testkit.contract.HostStateStoreContract}), with what they need
 * ({@link io.descoped.dc.testkit.contract.ContractSite}, {@link io.descoped.dc.testkit.contract.ContractKey}); those
 * of a connector, which run texts with dc, are in data-collector-testkit, package
 * {@code io.descoped.dc.testkit.connector}.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.contract;
