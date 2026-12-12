package io.descoped.dc.api.model.api;

/**
 * A step of a function, run on the document at hand: the response of a {@link Request} or of a page of a {@link Feed},
 * or one item of it.
 */
public sealed interface Step permits Call, Items, StoreStep, Each, ProcessStep {

    /**
     * The step's kind, the name metrics and health show for it.
     *
     * @return the kind
     */
    String kind();
}
