package io.descoped.dc.server.language;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.ServiceLoader;
import java.util.TreeMap;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The test kit refuses a plug-in's feature named as one every server of dc has besides the built-in ones
 * ({@link FeatureDocuments#dcFeatures()}): the providers of features the server has itself, core's and those of the
 * plug-ins the image ships, which are this module's dependencies, are exactly those, each by its provider's class.
 */
class DcFeaturesTest {

    @Test
    void theKitNamesEveryFeatureTheServerHasBesideTheBuiltInOnes() {
        Map<String, String> has = new TreeMap<>();
        add(has, QueryLanguage.class, QueryLanguage::name);
        add(has, FunctionProvider.class, FunctionProvider::name);
        add(has, SignerProvider.class, SignerProvider::name);
        add(has, FetcherProvider.class, FetcherProvider::name);
        add(has, ConnectorProvider.class, ConnectorProvider::name);

        assertEquals(new TreeMap<>(FeatureDocuments.dcFeatures()), has);
    }

    private static <S> void add(Map<String, String> has, Class<S> service, Function<S, String> name) {
        for (ServiceLoader.Provider<S> provider : Providers.own(service)) {
            has.put(name.apply(provider.get()), provider.type().getName());
        }
    }
}
