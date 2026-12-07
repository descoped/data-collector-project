package io.descoped.dc.core.http;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.Flow;

/**
 * An HTTP request.
 */
public interface Request {

    /**
     * A builder of a request on {@code java.net.http}.
     *
     * @return the builder
     */
    static Builder newRequestBuilder() {
        return new HttpRequestDelegate.RequestBuilder();
    }

    /**
     * The URL.
     *
     * @return the URL
     */
    String url();

    /**
     * The method.
     *
     * @return the method
     */
    Method method();

    /**
     * The headers.
     *
     * @return the headers
     */
    Headers headers();

    /**
     * The underlying request.
     *
     * @return the request
     */
    Object getDelegate();

    /**
     * An HTTP method.
     */
    enum Method {
        /**
         * PUT.
         */
        PUT,
        /**
         * POST.
         */
        POST,
        /**
         * GET.
         */
        GET,
        /**
         * DELETE.
         */
        DELETE,
        /**
         * OPTIONS.
         */
        OPTIONS,
        /**
         * HEAD.
         */
        HEAD;
    }

    /**
     * A builder of a {@link Request}.
     */
    interface Builder {
        /**
         * Sets the URL.
         *
         * @param url the URL
         * @return this builder
         */
        Builder url(String url);

        /**
         * Makes a PUT request with a body.
         *
         * @param bytes the body
         * @return this builder
         */
        Builder PUT(byte[] bytes);

        /**
         * Makes a PUT request with a body.
         *
         * @param bodyPublisher the body
         * @return this builder
         */
        Builder PUT(Flow.Publisher<ByteBuffer> bodyPublisher);

        /**
         * Makes a POST request with a body.
         *
         * @param bytes the body
         * @return this builder
         */
        Builder POST(byte[] bytes);

        /**
         * Makes a POST request with a body.
         *
         * @param bodyPublisher the body
         * @return this builder
         */
        Builder POST(Flow.Publisher<ByteBuffer> bodyPublisher);

        /**
         * Makes a GET request.
         *
         * @return this builder
         */
        Builder GET();

        /**
         * Makes a DELETE request.
         *
         * @return this builder
         */
        Builder DELETE();

        /**
         * Makes a HEAD request.
         *
         * @return this builder
         */
        Builder HEAD();

        /**
         * Adds a header value.
         *
         * @param name  the name
         * @param value the value
         * @return this builder
         */
        Builder header(String name, String value);

        /**
         * Sets whether the request asks for {@code 100 Continue}.
         *
         * @param enable {@code true} to ask
         * @return this builder
         */
        Builder expectContinue(boolean enable);

        /**
         * Sets the request timeout.
         *
         * @param duration the timeout
         * @return this builder
         */
        Builder timeout(Duration duration);

        /**
         * Builds the request.
         *
         * @return the request
         */
        Request build();
    }

}
