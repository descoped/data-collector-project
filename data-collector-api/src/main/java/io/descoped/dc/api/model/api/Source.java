package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Where the source of a specification is, and how to reach it. A URL of a request that, filled in, starts with
 * {@code /} is the source's URL followed by it; any other URL is used as it is. Its headers are sent with every
 * request to the origin of its URL (its scheme, host and port), and its signer signs each of them; its certificate is
 * the client certificate of every request. Its limits, what it allows and how it speaks, hold for every request of a
 * run to the host of its URL; the limits of another host the run reaches are its {@code limits for} blocks.
 *
 * @param url         the URL of the source, which may read the specification's parameters
 * @param headers     the headers every request sends, the values by header name, in the order written: a name
 *                    written twice has two values
 * @param certificate the name of the bundle of the client certificate the requests use, or {@code null} for none
 * @param limits      the limits of the host of the source's URL (its {@code limits} block), or {@code null} for none
 * @param limitsFor   the limits of other hosts (its {@code limits for} blocks), in the order written
 * @param signer      the signer of every request to the origin of the source's URL, or {@code null} for none
 */
public record Source(Value url, Map<String, List<Value>> headers, String certificate, Limits limits,
                     List<LimitsFor> limitsFor, Signer signer) {

    /**
     * Creates the source, with an unmodifiable copy of its headers, in the order given.
     *
     * @param url         the URL
     * @param headers     the headers every request sends
     * @param certificate the name of the bundle of the client certificate, or {@code null}
     * @param limits      the limits of the source's host, or {@code null}
     * @param limitsFor   the limits of other hosts
     * @param signer      the signer of every request to the source's origin, or {@code null}
     * @throws NullPointerException     if the URL, the headers or the limits of other hosts are {@code null}, or a
     *                                  header's list of values or the limits of other hosts hold {@code null}
     * @throws IllegalArgumentException if the certificate or a header's name is blank, or a header has no value
     */
    public Source {
        Objects.requireNonNull(url, "url");
        headers = ModelCollections.mapOfLists(headers, "headers");
        ModelCollections.optionalName(certificate, "certificate");
        limitsFor = ModelCollections.list(limitsFor, "limitsFor");
    }

    /**
     * A source without limits and without a signer: dc's host limiter holds its own starting points and learns the host.
     *
     * @param url         the URL
     * @param headers     the headers every request sends
     * @param certificate the name of the bundle of the client certificate, or {@code null}
     * @return the source
     */
    public static Source unlimited(Value url, Map<String, List<Value>> headers, String certificate) {
        return new Source(url, headers, certificate, null, List.of(), null);
    }

    /**
     * The names of the headers, the certificate, the limits and the signer, without the URL, a header's value or an
     * argument of the signer: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Source[headers=" + headers.keySet() + (certificate == null ? "" : ", certificate=" + certificate)
                + (limits == null ? "" : ", limits=" + limits) + (limitsFor.isEmpty() ? "" : ", limitsFor=" + limitsFor)
                + (signer == null ? "" : ", signer=" + signer) + "]";
    }
}
