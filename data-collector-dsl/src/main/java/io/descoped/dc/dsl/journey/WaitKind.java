package io.descoped.dc.dsl.journey;

/**
 * What a <code>wait for</code> of a journey waits for.
 */
public enum WaitKind {
    /**
     * <code>url value</code>: the URL of the page starts with the value.
     */
    URL("url"),
    /**
     * <code>text value</code>: the page shows the text.
     */
    TEXT("text"),
    /**
     * <code>redirect</code>: the session caught the issuer's redirect of the login of the authorization code grant that
     * goes through the journey.
     */
    REDIRECT("redirect"),
    /**
     * A query: the page has an element the selector matches.
     */
    ELEMENT(null);

    private final String word;

    WaitKind(String word) {
        this.word = word;
    }

    /**
     * The keyword after <code>wait for</code>, or {@code null} for an element, whose query comes right after it.
     *
     * @return the keyword
     */
    public String word() {
        return word;
    }
}
