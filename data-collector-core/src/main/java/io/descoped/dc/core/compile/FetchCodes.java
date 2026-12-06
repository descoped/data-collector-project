package io.descoped.dc.core.compile;

/**
 * The codes of a {@code fetch with} that the check of a specification refuses.
 */
public final class FetchCodes {

    /**
     * A {@code fetch with} that names {@code http}, which is the fetcher of every request without the line and is
     * never named, or a name the {@code uses} line names that is not a fetcher dc has. A fetcher the uses line does not
     * name, or one dc does not have, is a finding of conformance ({@code spec.*}).
     */
    public static final String UNKNOWN = "fetch.unknown";

    /**
     * A {@code fetch with} that misses an option its fetcher requires, gives one it does not take, gives a value of
     * another type than the option's, or gives options the fetcher's own check refuses.
     */
    public static final String OPTIONS = "fetch.options";

    /**
     * A request through another fetcher than {@code http} that names a login or a signer, whose URL, as its text says,
     * goes to the source when the source has a signer, or that has a header of its own that is secret, by its name or
     * by what it holds: a fetcher may make requests of its own, which dc cannot sign, and no secret goes to it.
     */
    public static final String CREDENTIALS = "fetch.credentials";

    private FetchCodes() {
    }
}
