package io.descoped.dc.api.model;

/**
 * A step that writes the response, the variables and the document at hand to the log, for an author who is trying a
 * specification out.
 */
public record Console() implements Step {

    /**
     * {@code Console}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Console";
    }
}
