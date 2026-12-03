package io.descoped.dc.api.node;

/**
 * An identity of the specification's security configuration.
 */
public sealed interface Identity extends Leaf permits JwtIdentity {

    /**
     * The identity's id.
     *
     * @return the id
     */
    String id();

}
