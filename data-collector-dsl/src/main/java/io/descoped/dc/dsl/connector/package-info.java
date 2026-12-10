/**
 * The connectors, features that a plug-in brings with words of their own: one grammar reads every connector by its
 * tables, and one printing prints it; both are package-private and installed through the core's seam
 * ({@link io.descoped.dc.dsl.connector.Connectors}). A connector's function is its name, an id and a block,
 * {@code catalog books { ... }}; its other words stand only in its own blocks, each
 * followed by the parts its table gives, and the syntax keeps what was written as pieces in order.
 */
package io.descoped.dc.dsl.connector;
