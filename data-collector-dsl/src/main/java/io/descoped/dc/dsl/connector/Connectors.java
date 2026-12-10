package io.descoped.dc.dsl.connector;

import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.language.Feature;

/**
 * The one grammar and printing of every connector, which the core asks for by {@link #NAME}. They are package-private,
 * since their signatures name types of the core, which the module does not export, and are installed through the
 * core's seam when this class loads.
 */
public final class Connectors {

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
