package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Where the source of a specification is, and how to reach it. A URL of a request that, filled in, starts with
 * {@code /} is the source's URL followed by it; any other URL is used as it is. Its headers are sent with every
 * request to the origin of its URL (its scheme, host and port), and its signer signs each of them; its certificate is
 * the client certificate of every request. What it allows, how many requests at once and how many in a time, holds
 * for every request of a run to the host of its URL.
 *
 * @param url         the URL of the source, which may read the specification's parameters
 * @param headers     the headers every request sends, the values by header name, in the order written: a name
 *                    written twice has two values
 * @param certificate the name of the bundle of the client certificate the requests use, or {@code null} for none
 * @param atOnce      the most requests to the source's host in flight at once, from 1, or {@code null} for no limit
 * @param rate        the most requests to the source's host in a time, or {@code null} for no limit
 * @param signer      the signer of every request to the origin of the source's URL, or {@code null} for none
 */
public record Source(Value url, Map<String, List<Value>> headers, String certificate, Integer atOnce, Rate rate,
                     Signer signer) {

    /**
     * Creates the source, with an unmodifiable copy of its headers, in the order given.
     *
     * @param url         the URL
     * @param headers     the headers every request sends
     * @param certificate the name of the bundle of the client certificate, or {@code null}
     * @param atOnce      the most requests in flight at once, or {@code null}
     * @param rate        the most requests in a time, or {@code null}
     * @param signer      the signer of every request to the source's origin, or {@code null}
     * @throws NullPointerException     if the URL or the headers are {@code null}, or a header's list of values holds
     *                                  {@code null}
     * @throws IllegalArgumentException if the certificate or a header's name is blank, a header has no value, or the
     *                                  most requests at once is less than 1
     */
    public Source {
        Objects.requireNonNull(url, "url");
        headers = ModelCollections.mapOfLists(headers, "headers");
        ModelCollections.optionalName(certificate, "certificate");
        if (atOnce != null && atOnce < 1) {
            throw new IllegalArgumentException("atOnce is less than 1: " + atOnce);
        }
    }

    /**
     * A source without limits and without a signer: as many requests at once as the run's threads send, at any rate.
     *
     * @param url         the URL
     * @param headers     the headers every request sends
     * @param certificate the name of the bundle of the client certificate, or {@code null}
     * @return the source
     */
    public static Source unlimited(Value url, Map<String, List<Value>> headers, String certificate) {
        return new Source(url, headers, certificate, null, null, null);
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
                + (atOnce == null ? "" : ", atOnce=" + atOnce) + (rate == null ? "" : ", rate=" + rate)
                + (signer == null ? "" : ", signer=" + signer) + "]";
    }
}
