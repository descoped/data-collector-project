import io.descoped.dc.api.content.ContentStoreInitializer;

/**
 * The content store provider {@code rawdata}: content to rawdata-client topics, optionally encrypted.
 */
module io.descoped.dc.content.rawdata {

    requires io.descoped.service.provider.api;
    requires transitive io.descoped.rawdata.api;
    requires transitive io.descoped.dc.api;
    requires io.descoped.encryption.util;
    // ContentKeys.of takes the keys as Secrets
    requires transitive io.descoped.safe;
    requires io.descoped.secrets.api;

    requires org.slf4j;

    provides ContentStoreInitializer with io.descoped.dc.content.provider.rawdata.RawdataClientContentStoreInitializer;

    exports io.descoped.dc.content.provider.rawdata;
}
