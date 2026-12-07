/**
 * An application that embeds dc, on the module path: it reads, checks, runs and dry-runs a specification with the
 * embedding API of core (docs/sdk.md, "Embedding dc").
 */
module io.descoped.dc.samples.embedding {
    requires io.descoped.dc.core; // gives the plug-in API, io.descoped.dc.api, too
    requires io.descoped.dc.dsl.model;
}
