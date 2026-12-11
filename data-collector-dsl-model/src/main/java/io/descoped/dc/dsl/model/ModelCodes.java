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
     * Two logins (<code>auth</code>) with the same name.
     */
    public static final String DUPLICATE_AUTH = "model.duplicate-auth";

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
     * A kind of document written twice in the <code>keep</code> of a crawl.
     */
    public static final String DUPLICATE_KIND = "model.duplicate-kind";

    /**
     * A source of sitemaps written twice in the <code>sitemaps from</code> of a crawl: {@code robots}, or the same URL
     * written whole. The compile of core reports two URLs written whole whose canonical forms are the same.
     */
    public static final String DUPLICATE_SITEMAP = "model.duplicate-sitemap";

    /**
     * A number outside its range: a status code that is not from 100 to 599, a duration of zero or one too long to
     * hold, a number of a <code>limits</code> block below 1 or above the largest it holds, or a
     * <code>pages at most</code> of a crawl below 1.
     */
    public static final String OUT_OF_RANGE = "model.out-of-range";

    /**
     * A range of status codes whose first code is above its last.
     */
    public static final String REVERSED_RANGE = "model.reversed-range";

    /**
     * Two lines of one <code>limits</code> block that say the same: two <code>at most n at once</code>, two that count
     * in a time (<code>per second</code>, <code>per minute</code>), one status twice in <code>busy when status</code>
     * or in <code>blocked when status</code>, or two <code>blocked when body under</code>.
     */
    public static final String DUPLICATE_LIMIT = "model.duplicate-limit";

    /**
     * Two <code>limits</code> blocks of the source without <code>for</code>: the host of the source's URL has one.
     */
    public static final String DUPLICATE_LIMITS = "model.duplicate-limits";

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
     * specification, the certificate, the client certificate of a login, the charset of a part, the processor of a
     * <code>process</code> and the values of an <code>accept ... when</code>; and a <code>${</code> in a text in
     * quotes that is an argument of a call, which is plain text.
     */
    public static final String NOT_PLAIN_TEXT = "model.not-plain-text";

    /**
     * An empty or blank string where the model needs a name: the name of the specification, the topic, the
     * certificate, the client certificate of a login, the charset of a part and the processor of a <code>process</code>.
     */
    public static final String BLANK_TEXT = "model.blank-text";

    /**
     * A journey with both what a journey in a browser has (a URL, a <code>fetch with</code> or a step in the browser)
     * and a request of a journey by requests: a journey walks in a browser or by requests, never both.
     */
    public static final String JOURNEY_MIXED = "model.journey-mixed";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(DUPLICATE_FUNCTION, DUPLICATE_PARAMETER,
            DUPLICATE_AUTH, DUPLICATE_ARGUMENT, DUPLICATE_STATE, DUPLICATE_ITEM_VARIABLE,
            DUPLICATE_BINDING, DUPLICATE_NEXT, DUPLICATE_KIND, DUPLICATE_SITEMAP,
            OUT_OF_RANGE, REVERSED_RANGE, DUPLICATE_LIMIT,
            DUPLICATE_LIMITS,
            MISPLACED_TERM,
            ESCAPED_PLACEHOLDER,
            NOT_PLAIN_TEXT, BLANK_TEXT, JOURNEY_MIXED);

    private ModelCodes() {
    }
}
