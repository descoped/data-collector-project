/**
 * The reader of API documents {@code odata}: an OData {@code $metadata} document, CSDL XML 4.0 and 4.01, read with the
 * JDK's StAX parser into the outline dc drafts a specification from. A plug-in on the reader interface of
 * {@code io.descoped.dc.api.draft} alone. It reads no reference of a document and refuses a DOCTYPE, so it fetches
 * nothing. The module exports nothing: dc finds the reader by its name among the providers of
 * {@link io.descoped.dc.api.draft.ApiDocumentReader}.
 */
module io.descoped.dc.apidoc.odata {

    requires io.descoped.dc.api;
    requires java.xml;

    provides io.descoped.dc.api.draft.ApiDocumentReader with io.descoped.dc.apidoc.odata.ODataReader;
}
