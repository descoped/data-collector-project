/**
 * The service interface of a connector, a feature that reads one product's API in words of its own:
 * {@link io.descoped.dc.api.connector.ConnectorProvider}, with its words ({@code io.descoped.dc.api.grammar}) and its
 * own check of what a text wrote ({@code io.descoped.dc.api.model.connector.Connector}). How a connector runs comes
 * with the first connector that runs.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.connector;
