/**
 * A plug-in under test, loaded as dc's server loads it: {@link io.descoped.dc.testkit.plugin.PluginCheck} reads its
 * module into a layer of its own with the server's own loader and checks, and fails as the server would refuse it.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.plugin;
