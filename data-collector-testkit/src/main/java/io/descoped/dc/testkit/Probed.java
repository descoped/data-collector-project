package io.descoped.dc.testkit;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a source answered the one request of a request function or of a feed's first page, sent as a run sends it,
 * with no step run and nothing stored ({@link SpecificationCase#probe}). The kit's own record of dc's probe, so a test
 * names no class of dc's engine.
 *
 * @param method         the method of the request, or {@code null} when the probe failed before an answer
 * @param url            the URL of the request, as dc shows it, or {@code null}
 * @param requestHeaders the headers sent, by name, a secret's value masked
 * @param status         the status of the answer, or {@code null} when there is none
 * @param finalUrl       the URL the answer is from, at the end of its redirects, as dc shows it, or {@code null}
 * @param headers        the headers of the answer, by name
 * @param contentType    the content type of the answer, or {@code null}
 * @param body           the body of the answer, or {@code null} when there is none
 * @param failure        why the probe has no answer, or {@code null}
 */
public record Probed(String method, String url, Map<String, List<String>> requestHeaders, Integer status,
                     String finalUrl, Map<String, List<String>> headers, String contentType, byte[] body,
                     String failure) {

    /**
     * Copies the headers and the body.
     *
     * @param method         the method
     * @param url            the URL
     * @param requestHeaders the headers sent
     * @param status         the status
     * @param finalUrl       the final URL
     * @param headers        the headers of the answer
     * @param contentType    the content type
     * @param body           the body
     * @param failure        the failure
     */
    public Probed {
        requestHeaders = copy(requestHeaders);
        headers = copy(headers);
        body = body == null ? null : body.clone();
    }

    /**
     * The body, a copy.
     *
     * @return the body, or {@code null}
     */
    @Override
    public byte[] body() {
        return body == null ? null : body.clone();
    }

    /**
     * The body as UTF-8 text.
     *
     * @return the text, or {@code null} when there is no answer
     */
    public String text() {
        return body == null ? null : new String(body, StandardCharsets.UTF_8);
    }

    private static Map<String, List<String>> copy(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        if (headers != null) {
            headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        }
        return Collections.unmodifiableMap(copy);
    }

    // the body's size, never the body
    @Override
    public String toString() {
        return "Probed[method=" + method + ", url=" + url + ", status=" + status + ", contentType=" + contentType
                + ", body=" + (body == null ? "none" : body.length + " bytes") + ", failure=" + failure + "]";
    }
}
