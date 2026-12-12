/**
 * What dc's own modules share of the providers of the plug-in API: the one lookup of the providers, dc's own and the
 * plug-ins' ({@link io.descoped.dc.api.internal.Providers}), and the loading of plug-ins as the server loads them
 * ({@link io.descoped.dc.api.internal.PluginLoader}), which the test kit loads a plug-in under test with, and the one
 * reading of a duration in dc's configuration ({@link io.descoped.dc.api.internal.ConfigurationDuration}). Exported to
 * core, server-base, the server and the test kit alone: no plug-in sees it.
 */
package io.descoped.dc.api.internal;
