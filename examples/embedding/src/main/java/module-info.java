/**
 * An application that embeds dc, on the module path: it reads, checks, runs and dry-runs a specification with the
 * embedding API of core (docs/developer/embedding.md).
 */
module io.descoped.dc.examples.embedding {
    requires io.descoped.dc.core; // gives the plug-in API, io.descoped.dc.api, too
    requires io.descoped.dc.dsl.model;
}
