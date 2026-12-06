package io.descoped.dc.core.compile;

/**
 * The codes of a {@code signed by} that the check of a specification refuses.
 */
public final class SignerCodes {

    /**
     * A {@code signed by} names a signer its provider does not give. A provider the specification does not name on
     * its uses line, or dc does not have, is a finding of conformance ({@code spec.*}).
     */
    public static final String UNKNOWN = "signer.unknown";

    /**
     * A {@code signed by} that misses an argument of its signer, or gives one the signer does not take, as its
     * provider says.
     */
    public static final String ARGUMENTS = "signer.arguments";

    private SignerCodes() {
    }
}
