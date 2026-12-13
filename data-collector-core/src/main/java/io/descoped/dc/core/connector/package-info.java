/**
 * The connectors: a feature a plug-in brings, which reads one product's API in words of its own. The providers
 * installed ({@link io.descoped.dc.core.connector.ConnectorProviders}), the values of a connector's block, with their
 * places ({@link io.descoped.dc.core.connector.ConnectorValues}), its checks
 * ({@link io.descoped.dc.core.connector.ConnectorChecks}, with the codes of
 * {@link io.descoped.dc.core.connector.ConnectorCodes}), which the compile calls, and its run: the walk
 * ({@link io.descoped.dc.core.connector.WalkLoop}, the start of its specification, which the engine calls through
 * {@link io.descoped.dc.core.engine.StartRun}), with the rules its calls are held to
 * ({@link io.descoped.dc.core.connector.ConnectorRefusedException}) and its checkpoints
 * ({@link io.descoped.dc.core.connector.WalkSettings}). It takes from {@code engine} (the stream, the requests);
 * {@code ModelEngine}, which puts a run together in {@code executor}, runs it, and the compile and the language read
 * its providers. Not exported.
 */
package io.descoped.dc.core.connector;
