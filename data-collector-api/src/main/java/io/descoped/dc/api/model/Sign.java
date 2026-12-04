package io.descoped.dc.api.model;

/**
 * A grant signed by an identity before a body is given: the signed grant is bound to a variable that the body reads.
 *
 * @param identity the id of the {@link JwtIdentity} that signs
 * @param bind     the name of the variable the signed grant is bound to
 */
public record Sign(String identity, String bind) {

    /**
     * Creates the sign.
     *
     * @param identity the id of the identity
     * @param bind     the name of the variable
     * @throws NullPointerException     if a name is {@code null}
     * @throws IllegalArgumentException if a name is blank
     */
    public Sign {
        ModelCollections.name(identity, "identity");
        ModelCollections.name(bind, "bind");
    }
}
