/**
 * The builders of the specification DSL: each builder holds the settings of one node and builds the immutable node
 * tree of {@code io.descoped.dc.api.node} that the engine runs. A builder is a mutable tool: it compares by identity
 * and prints no settings; what it builds is the value to compare.
 */
package io.descoped.dc.api.node.builder;
