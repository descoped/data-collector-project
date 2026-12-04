package io.descoped.dc.core.engine;

import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.http.Response;

/**
 * A response a function fetched, with what the content store writes in a manifest about its request.
 *
 * @param response the response
 * @param info     the request's URL, status, masked headers and duration
 */
record Fetched(Response response, HttpRequestInfo info) {

    /**
     * The body, read into memory; empty when the body went to a file.
     *
     * @return the body
     */
    byte[] body() {
        return response.body();
    }
}
