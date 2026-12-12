/**
 * Reads the text of a specification into the model of the Data Collector, and prints the model as text:
 * {@link io.descoped.dc.dsl.model.SpecificationReader} parses a text with {@code io.descoped.dc.dsl}, turns its syntax
 * tree into the records of {@code io.descoped.dc.api.model}, reports what the model cannot hold as diagnostics with
 * their places in the text, and gives a {@link io.descoped.dc.dsl.model.TextPlaces} from the model's functions, steps
 * and fields to the text. {@link io.descoped.dc.dsl.model.SpecificationPrinter} builds the syntax tree of a model and
 * formats it, and reports what the text cannot say as diagnostics. The readers and writers of each feature are in a
 * package of the feature ({@code api}, {@code crawl}, {@code journey}, {@code auth}, and {@code connector} for every
 * connector, by its tables); they and {@code core}, which they share, are not exported. The package {@code draft}
 * drafts a model from the outline of an API document ({@code io.descoped.dc.api.draft}), with notes the printer prints
 * as comments.
 */
module io.descoped.dc.dsl.model {
    // The model, the diagnostics and the step addresses of this module's API are types of data-collector-api.
    requires transitive io.descoped.dc.api;
    // The language a text is read and a model printed in is a type of data-collector-dsl.
    requires transitive io.descoped.dc.dsl;

    // the readers and writers of the features, and what they share, are in packages that are not exported
    exports io.descoped.dc.dsl.model;
    // the drafts of specifications from the outlines of API documents
    exports io.descoped.dc.dsl.model.draft;
}
