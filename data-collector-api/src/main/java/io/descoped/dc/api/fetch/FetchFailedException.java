package io.descoped.dc.api.fetch;

import java.io.IOException;

/**
 * The failure of a fetch with a reason the fetcher wrote itself, which dc may log: its own words and the names it
 * chose (a key of the configuration, a status, the class of an exception), never a URL's path or query, a part of a
 * document, a value of the configuration or the message of another library's exception, which may hold any of them.
 * dc logs the class of every failure of a fetch, and the reason of this one beside it, so an operator sees why an
 * attempt failed (a browser that cannot be reached, that refuses the name it is reached by). The attempt fails as one
 * that throws any {@link IOException} does, and is tried again while attempts are left.
 */
public class FetchFailedException extends IOException {

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param reason why the fetch failed, in the fetcher's own words: no URL's path or query, no part of a document,
     *               no value and no other exception's message
     */
    public FetchFailedException(String reason) {
        super(reason);
    }

    /**
     * Why the fetch failed, as the fetcher wrote it.
     *
     * @return the reason
     */
    public String reason() {
        return getMessage();
    }
}
