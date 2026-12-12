import io.descoped.dc.api.content.ContentStoreProvider;

/**
 * The content store provider {@code rawdata}: content to rawdata-client topics, optionally encrypted. The module
 * exports nothing: dc finds the store by its name among the providers of {@link ContentStoreProvider}.
 */
module io.descoped.dc.content.rawdata {

    requires io.descoped.service.provider.api;
    requires io.descoped.rawdata.api;
    requires io.descoped.dc.api;
    requires io.descoped.encryption.util;
    requires io.descoped.safe;
    requires io.descoped.secrets.api;

    requires org.slf4j;

    provides ContentStoreProvider with io.descoped.dc.content.rawdata.RawdataContentStoreProvider;
}
