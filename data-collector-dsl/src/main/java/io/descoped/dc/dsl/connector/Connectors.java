package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.language.Feature;

/**
 * The one grammar and printing of every connector, which the core asks for by {@link #NAME}. They are package-private,
 * since their signatures name types of the core, which the module does not export, and are installed through the
 * core's seam when this class loads.
 */
public final class Connectors {

    // Not a literal, on purpose: a literal would be a constant, which javac copies into BuiltIn.FEATURES, so naming it
    // there would not load this class, and the static block below, which installs the grammar, would never run. A
    // value computed when the class loads makes BuiltIn's naming of it load the class, and so install the grammar.
    /**
     * The name the grammar and the printing of the connectors are installed under: their kind, {@code connector}.
     */
    public static final String NAME = Feature.Kind.CONNECTOR.written();

    // the grammar and the printing are package-private: the module's code gets them through the core's seam
    static {
        Features.install(NAME, (parser, handles) -> {
            ConnectorGrammar grammar = new ConnectorGrammar(parser);
            return new Features.Built(grammar, grammar);
        }, new ConnectorPrinting());
    }

    private Connectors() {
    }
}
