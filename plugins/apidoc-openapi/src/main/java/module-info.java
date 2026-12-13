/**
 * The reader of API documents {@code openapi}: an OpenAPI 3.0 or 3.1 document, JSON or YAML, read with Jackson's
 * streaming parser and its YAML module into the outline dc drafts a specification from. A plug-in on the reader
 * interface of {@code io.descoped.dc.api.draft} alone. It follows only a reference within the document and refuses
 * one to another, so it fetches nothing. The module exports nothing: dc finds the reader by its name among the
 * providers of {@link io.descoped.dc.api.draft.ApiDocumentReader}. Jackson's streaming parser comes with the plug-in
 * API; Jackson's YAML module and SnakeYAML, which dc does not have, go in the plug-in's folder beside its jar.
 */
module io.descoped.dc.apidoc.openapi {

    requires io.descoped.dc.api;
    requires com.fasterxml.jackson.core;
    requires com.fasterxml.jackson.dataformat.yaml;
    requires org.yaml.snakeyaml;

    provides io.descoped.dc.api.draft.ApiDocumentReader with io.descoped.dc.apidoc.openapi.OpenApiReader;
}
