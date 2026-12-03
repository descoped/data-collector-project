package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.JwtIdentity;

/**
 * Builds a {@link JwtIdentity}: the header and claims of a JWT that the engine signs and sends as a grant.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class JwtIdentityBuilder extends IdentityBuilder {

    @JsonUnwrapped
    JwtHeaderClaims headerClaims;
    @JsonUnwrapped
    JwtClaims claims;

    /**
     * Creates the builder.
     *
     * @param id           the identity's id
     * @param headerClaims the header settings of the token
     * @param claims       the claims of the token
     */
    public JwtIdentityBuilder(String id, JwtHeaderClaims headerClaims, JwtClaims claims) {
        super(BuilderType.JwtIdentity, id);
        this.headerClaims = headerClaims;
        this.claims = claims;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    public <R extends Base> R build(BuildContext buildContext) {
        return (R) new JwtIdentity(id, headerClaims, claims);
    }
}
