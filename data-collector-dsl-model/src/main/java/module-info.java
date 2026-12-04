/**
 * Reads the text of a specification into the model of the Data Collector:
 * {@link io.descoped.dc.dsl.model.SpecificationReader} parses a text with {@code io.descoped.dc.dsl}, turns its syntax
 * tree into the records of {@code io.descoped.dc.api.model}, reports what the model cannot hold as diagnostics with
 * their places in the text, and gives a {@link io.descoped.dc.dsl.model.SourceMap} from the model's functions, steps
 * and fields to the text.
 */
module io.descoped.dc.dsl.model {
    // The model, the diagnostics and the step addresses of this module's API are types of data-collector-api.
    requires transitive io.descoped.dc.api;
    requires io.descoped.dc.dsl;

    exports io.descoped.dc.dsl.model;
}
