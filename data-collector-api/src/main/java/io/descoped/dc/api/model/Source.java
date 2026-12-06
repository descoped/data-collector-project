package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Where the source of a specification is, and how to reach it. A URL of a request that, filled in, starts with
 * {@code /} is the source's URL followed by it; any other URL is used as it is. Its headers are sent with every
 * request, and its certificate is the client certificate of every request.
 *
 * @param url         the URL of the source, which may read the specification's parameters
 * @param headers     the headers every request sends, the values by header name, in the order written: a name
 *                    written twice has two values
 * @param certificate the name of the bundle of the client certificate the requests use, or {@code null} for none
 */
public record Source(Value url, Map<String, List<Value>> headers, String certificate) {

    /**
     * Creates the source, with an unmodifiable copy of its headers, in the order given.
     *
     * @param url         the URL
     * @param headers     the headers every request sends
     * @param certificate the name of the bundle of the client certificate, or {@code null}
     * @throws NullPointerException     if the URL or the headers are {@code null}, or a header's list of values holds
     *                                  {@code null}
     * @throws IllegalArgumentException if the certificate or a header's name is blank, or a header has no value
     */
    public Source {
        Objects.requireNonNull(url, "url");
        headers = ModelCollections.mapOfLists(headers, "headers");
        ModelCollections.optionalName(certificate, "certificate");
    }

    /**
     * The names of the headers and the certificate, without the URL or a header's value: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Source[headers=" + headers.keySet() + (certificate == null ? "" : ", certificate=" + certificate)
                + "]";
    }
}
