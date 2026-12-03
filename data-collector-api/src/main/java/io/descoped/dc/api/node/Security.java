package io.descoped.dc.api.node;

import java.util.List;

/**
 * The specification's security configuration.
 *
 * @param sslBundleName the name of the SSL bundle (business certificate) the client uses, or {@code null} if none is
 *                      set
 * @param identities    the identities of the specification
 */
public record Security(String sslBundleName, List<Identity> identities) implements Configuration {

    /**
     * Creates the configuration, with an unmodifiable copy of the identities, in the order given.
     *
     * @param sslBundleName the name of the SSL bundle, or {@code null} for none
     * @param identities    the identities
     */
    public Security {
        identities = NodeCollections.list(identities);
    }
}
