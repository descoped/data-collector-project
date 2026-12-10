package io.descoped.dc.api.connector;

import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Problem;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.connector.Connector;

import java.util.List;

/**
 * A connector a deployment gives specifications: it reads one product's API, in words of its own, which a text writes
 * in a function named after it: {@code catalog books { ... }}. It is a feature of the language of its own, which
 * builds on {@code api}: a specification that uses it names it on its {@code uses} line, with the version it is
 * written for ({@code uses api 1, catalog 1}).
 * <p>
 * Its words are data ({@link #grammar()}): dc reads every connector with one grammar driven by them, and gives the
 * connector what a text wrote as a tree of values ({@link Connector#lines()}), never as text to parse. Its words stand
 * only in its own blocks; only its name stands among dc's words, so a name that is a word of the language, or the name
 * of another feature, stops the provider from being installed, with an error that names both. A text that does not
 * name it reads as if it were not there.
 * <p>
 * It runs as a walk ({@link #walk}): the connector decides what to ask its source next and what to keep, and dc
 * sends every request, writes the stream and keeps the state of the walk ({@link WalkContext}). A specification with a
 * connector has it as its one function, beside its logins, and has a source.
 * <p>
 * A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. Its methods are cheap, do no I/O and
 * give the same every call. dc calls only the providers it found, by their names; it loads no class by a name of a
 * specification.
 */
public interface ConnectorProvider {

    /**
     * The name of the connector: the word of its function, and its feature's name on the {@code uses} line. An ASCII
     * letter or {@code _}, then ASCII letters, digits, {@code _} and {@code -}.
     *
     * @return the name
     */
    String name();

    /**
     * The version of the connector as a feature: a later minor only adds words, blocks and codes, each new word with
     * its {@code since}; a new major may change or remove them.
     *
     * @return the version
     */
    FeatureVersion version();

    /**
     * The title of the connector, for people: {@code The catalog}.
     *
     * @return the title
     */
    String title();

    /**
     * What the connector reads, in a sentence or two.
     *
     * @return the text
     */
    String meaning();

    /**
     * The connector's words.
     *
     * @return the grammar
     */
    FeatureGrammar grammar();

    /**
     * What is wrong with what a text wrote in the connector's block, beyond what its grammar says: dc has read the
     * block by the grammar, and checked that no value is a secret and that a setting or a call stands only in a hidden
     * slot. Pure: no I/O. Each problem names one of the lines it was given and a code of the grammar, and its message
     * names the slot and never its value.
     *
     * @param connector the function of the connector, as the text wrote it
     * @return the problems; empty when there are none
     */
    default List<Problem> check(Connector connector) {
        return List.of();
    }

    /**
     * The walk of one run of a connector's function: cheap, with no I/O, as every method of a provider; the walk does
     * its work when dc runs it ({@link Walk#run}).
     *
     * @param connector the function of the connector, as the text wrote it, checked
     * @return the walk
     */
    Walk walk(Connector connector);
}
