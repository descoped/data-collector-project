package io.descoped.dc.api.model;

/**
 * A function of a specification: it has an id, by which a {@link Call} and the specification's start name it.
 */
public sealed interface Function permits Request, Paginate {

    /**
     * The function's id.
     *
     * @return the id
     */
    String id();

    /**
     * The function's kind, the name metrics and health show for it.
     *
     * @return the kind
     */
    String kind();
}
