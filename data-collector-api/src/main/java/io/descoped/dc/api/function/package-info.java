/**
 * The service interface through which a deployment gives specifications functions of its own:
 * {@link io.descoped.dc.api.function.FunctionProvider}, each function a
 * {@link io.descoped.dc.api.function.ProvidedFunction}: what it does, takes and gives, and its
 * {@link io.descoped.dc.api.function.ValueFunction}.
 * The engine, which calls them, is in data-collector-core.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.function;
