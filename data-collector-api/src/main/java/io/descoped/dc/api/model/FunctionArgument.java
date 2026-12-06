package io.descoped.dc.api.model;

/**
 * An argument of a {@link FunctionCall}: a name ({@link Reference}), a whole number or a boolean ({@link Literal}), a
 * setting ({@link Setting}) or plain text ({@link Template} without a name or a call). Never another call.
 */
public sealed interface FunctionArgument permits Reference, Literal, Setting, Template {
}
