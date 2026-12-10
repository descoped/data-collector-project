/**
 * The words a connector brings to the text language, as data, and what a text wrote with them, as a tree of values.
 * <p>
 * A connector ({@link io.descoped.dc.api.connector.ConnectorProvider}) declares its words in a
 * {@link io.descoped.dc.api.grammar.FeatureGrammar}: its blocks, its words with the {@link io.descoped.dc.api.grammar.Part}s
 * that follow each, the words of dc's it takes and its codes. dc reads them with one grammar for every connector, so
 * the records hold only names, texts, numbers and lists: nothing that runs. What a text wrote in the connector's block
 * is given to the connector as {@link io.descoped.dc.api.grammar.Line}s of
 * {@link io.descoped.dc.api.grammar.Field}s, read by the names of the slots, never as a syntax node; a problem the
 * connector finds in them is a {@link io.descoped.dc.api.grammar.Problem} at one of those lines.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.grammar;
