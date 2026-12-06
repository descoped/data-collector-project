package io.descoped.dc.dsl.model;

import java.util.List;

/**
 * The codes of the diagnostics that {@link SpecificationReader} gives for a text the parser reads without a mistake,
 * but that the model cannot hold. Each names what is wrong; the parser's own codes start with {@code syntax.}.
 */
public final class ModelCodes {

    /**
     * Two functions with the same id.
     */
    public static final String DUPLICATE_FUNCTION = "model.duplicate-function";

    /**
     * Two parameters of the specification, or of one function, with the same name.
     */
    public static final String DUPLICATE_PARAMETER = "model.duplicate-parameter";

    /**
     * Two identities with the same id.
     */
    public static final String DUPLICATE_IDENTITY = "model.duplicate-identity";

    /**
     * Two logins (<code>auth</code>) with the same name.
     */
    public static final String DUPLICATE_AUTH = "model.duplicate-auth";

    /**
     * Two <code>claim</code> lines of an identity with the same name.
     */
    public static final String DUPLICATE_CLAIM = "model.duplicate-claim";

    /**
     * Two arguments of a <code>call</code> with the same name.
     */
    public static final String DUPLICATE_ARGUMENT = "model.duplicate-argument";

    /**
     * Two entries of the <code>with</code> block of a <code>store</code> with the same name.
     */
    public static final String DUPLICATE_STATE = "model.duplicate-state";

    /**
     * Two <code>var</code> lines of an <code>items</code> block with the same name.
     */
    public static final String DUPLICATE_ITEM_VARIABLE = "model.duplicate-item-variable";

    /**
     * Two bindings in the <code>with</code> of a query with the same name.
     */
    public static final String DUPLICATE_BINDING = "model.duplicate-binding";

    /**
     * Two <code>next</code> lines of one login with the same name.
     */
    public static final String DUPLICATE_NEXT = "model.duplicate-next";

    /**
     * A second line of a kind a block has at most one of: <code>topic</code> and <code>source</code> in the
     * specification, <code>certificate</code> in the source, <code>auth</code>, <code>body</code> and
     * <code>retry</code> in a request or a feed, <code>expires</code> in a request of a login, <code>start</code>,
     * <code>next</code> and <code>stop</code> in a feed, and each line but <code>claim</code> in an identity.
     */
    public static final String REPEATED_LINE = "model.repeated-line";

    /**
     * A request with both a <code>body</code> and <code>part</code> lines.
     */
    public static final String BODY_WITH_PARTS = "model.body-with-parts";

    /**
     * A specification without a <code>topic</code>.
     */
    public static final String MISSING_TOPIC = "model.missing-topic";

    /**
     * A feed without <code>start</code> or <code>next</code>, an identity without one of
     * <code>bundle</code>, <code>issuer</code>, <code>audience</code>, <code>scope</code> and <code>ttl</code>, or a
     * login without a <code>header</code> line.
     */
    public static final String MISSING_LINE = "model.missing-line";

    /**
     * A number outside its range: a status code that is not from 100 to 599, or a duration of zero or one too long to
     * hold.
     */
    public static final String OUT_OF_RANGE = "model.out-of-range";

    /**
     * A range of status codes whose first code is above its last.
     */
    public static final String REVERSED_RANGE = "model.reversed-range";

    /**
     * A term that takes no input after a <code>|</code>: <code>body</code>, <code>json-items</code> or
     * <code>xml-items</code>, each of which reads the response, a name alone, and a whole number or a boolean.
     */
    public static final String MISPLACED_TERM = "model.misplaced-term";

    /**
     * A string whose text holds a <code>${</code> that the author escaped: a template cannot hold it yet.
     */
    public static final String ESCAPED_PLACEHOLDER = "model.escaped-placeholder";

    /**
     * A placeholder (<code>${...}</code>) in a string where the model holds plain text: the name of the
     * specification, the certificate, the bundle of an identity, the charset of a part, the processor of a
     * <code>process</code> and the values of an <code>accept ... when</code>; and a <code>${</code> in a text in
     * quotes that is an argument of a call, which is plain text.
     */
    public static final String NOT_PLAIN_TEXT = "model.not-plain-text";

    /**
     * An empty or blank string where the model needs a name: the name of the specification, the topic, the
     * certificate, the bundle of an identity, the charset of a part and the processor of a <code>process</code>.
     */
    public static final String BLANK_TEXT = "model.blank-text";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(DUPLICATE_FUNCTION, DUPLICATE_PARAMETER, DUPLICATE_IDENTITY,
            DUPLICATE_AUTH, DUPLICATE_CLAIM, DUPLICATE_ARGUMENT, DUPLICATE_STATE, DUPLICATE_ITEM_VARIABLE, DUPLICATE_BINDING,
            DUPLICATE_NEXT, REPEATED_LINE, BODY_WITH_PARTS, MISSING_TOPIC, MISSING_LINE, OUT_OF_RANGE, REVERSED_RANGE,
            MISPLACED_TERM, ESCAPED_PLACEHOLDER, NOT_PLAIN_TEXT,
            BLANK_TEXT);

    private ModelCodes() {
    }
}
