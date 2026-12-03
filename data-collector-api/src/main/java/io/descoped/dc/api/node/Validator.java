package io.descoped.dc.api.node;

/**
 * A validator of a response.
 */
public sealed interface Validator extends Leaf permits HttpStatusValidation, HttpStatusRetryWhile {

}
