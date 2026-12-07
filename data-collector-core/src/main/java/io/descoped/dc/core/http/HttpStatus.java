package io.descoped.dc.core.http;

import java.util.Optional;

/**
 * The HTTP status codes that have a name, with their reason phrases (RFC 9110 and the IANA registry). A response may
 * have any status code from 100 to 599, and dc takes each as its number wherever a specification names one
 * ({@code accept 429}, {@code retry while 429 every 30s}); this list only gives a code its reason phrase in a message.
 */
public enum HttpStatus {

    /* 1XX: informational */

    /**
     * 100 Continue.
     */
    HTTP_CONTINUE(100, "Continue"),
    /**
     * 101 Switching Protocols.
     */
    HTTP_SWITCHING_PROTOCOLS(101, "Switching Protocols"),
    /**
     * 102 Processing.
     */
    HTTP_PROCESSING(102, "Processing"),
    /**
     * 103 Early Hints.
     */
    HTTP_EARLY_HINTS(103, "Early Hints"),

    /* 2XX: success */

    /**
     * 200 OK.
     */
    HTTP_OK(200, "OK"),
    /**
     * 201 Created.
     */
    HTTP_CREATED(201, "Created"),
    /**
     * 202 Accepted.
     */
    HTTP_ACCEPTED(202, "Accepted"),
    /**
     * 203 Non-Authoritative Information.
     */
    HTTP_NOT_AUTHORITATIVE(203, "Non-Authoritative Information"),
    /**
     * 204 No Content.
     */
    HTTP_NO_CONTENT(204, "No Content"),
    /**
     * 205 Reset Content.
     */
    HTTP_RESET(205, "Reset Content"),
    /**
     * 206 Partial Content.
     */
    HTTP_PARTIAL(206, "Partial Content"),
    /**
     * 207 Multi-Status.
     */
    HTTP_MULTI_STATUS(207, "Multi-Status"),
    /**
     * 208 Already Reported.
     */
    HTTP_ALREADY_REPORTED(208, "Already Reported"),
    /**
     * 226 IM Used.
     */
    HTTP_IM_USED(226, "IM Used"),

    /* 3XX: redirection */

    /**
     * 300 Multiple Choices.
     */
    HTTP_MULT_CHOICE(300, "Multiple Choices"),
    /**
     * 301 Moved Permanently.
     */
    HTTP_MOVED_PERM(301, "Moved Permanently"),
    /**
     * 302 Found.
     */
    HTTP_MOVED_TEMP(302, "Found"),
    /**
     * 303 See Other.
     */
    HTTP_SEE_OTHER(303, "See Other"),
    /**
     * 304 Not Modified.
     */
    HTTP_NOT_MODIFIED(304, "Not Modified"),
    /**
     * 305 Use Proxy.
     */
    HTTP_USE_PROXY(305, "Use Proxy"),
    /**
     * 307 Temporary Redirect.
     */
    HTTP_TEMPORARY_REDIRECT(307, "Temporary Redirect"),
    /**
     * 308 Permanent Redirect.
     */
    HTTP_PERMANENT_REDIRECT(308, "Permanent Redirect"),

    /* 4XX: client error */

    /**
     * 400 Bad Request.
     */
    HTTP_BAD_REQUEST(400, "Bad Request"),
    /**
     * 401 Unauthorized.
     */
    HTTP_UNAUTHORIZED(401, "Unauthorized"),
    /**
     * 402 Payment Required.
     */
    HTTP_PAYMENT_REQUIRED(402, "Payment Required"),
    /**
     * 403 Forbidden.
     */
    HTTP_FORBIDDEN(403, "Forbidden"),
    /**
     * 404 Not Found.
     */
    HTTP_NOT_FOUND(404, "Not Found"),
    /**
     * 405 Method Not Allowed.
     */
    HTTP_BAD_METHOD(405, "Method Not Allowed"),
    /**
     * 406 Not Acceptable.
     */
    HTTP_NOT_ACCEPTABLE(406, "Not Acceptable"),
    /**
     * 407 Proxy Authentication Required.
     */
    HTTP_PROXY_AUTH(407, "Proxy Authentication Required"),
    /**
     * 408 Request Timeout.
     */
    HTTP_CLIENT_TIMEOUT(408, "Request Timeout"),
    /**
     * 409 Conflict.
     */
    HTTP_CONFLICT(409, "Conflict"),
    /**
     * 410 Gone.
     */
    HTTP_GONE(410, "Gone"),
    /**
     * 411 Length Required.
     */
    HTTP_LENGTH_REQUIRED(411, "Length Required"),
    /**
     * 412 Precondition Failed.
     */
    HTTP_PRECON_FAILED(412, "Precondition Failed"),
    /**
     * 413 Content Too Large.
     */
    HTTP_ENTITY_TOO_LARGE(413, "Content Too Large"),
    /**
     * 414 URI Too Long.
     */
    HTTP_REQ_TOO_LONG(414, "URI Too Long"),
    /**
     * 415 Unsupported Media Type.
     */
    HTTP_UNSUPPORTED_TYPE(415, "Unsupported Media Type"),
    /**
     * 416 Range Not Satisfiable.
     */
    HTTP_RANGE_NOT_SATISFIABLE(416, "Range Not Satisfiable"),
    /**
     * 417 Expectation Failed.
     */
    HTTP_EXPECTATION_FAILED(417, "Expectation Failed"),
    /**
     * 421 Misdirected Request.
     */
    HTTP_MISDIRECTED(421, "Misdirected Request"),
    /**
     * 422 Unprocessable Content.
     */
    HTTP_UNPROCESSABLE(422, "Unprocessable Content"),
    /**
     * 423 Locked.
     */
    HTTP_LOCKED(423, "Locked"),
    /**
     * 424 Failed Dependency.
     */
    HTTP_FAILED_DEPENDENCY(424, "Failed Dependency"),
    /**
     * 425 Too Early.
     */
    HTTP_TOO_EARLY(425, "Too Early"),
    /**
     * 426 Upgrade Required.
     */
    HTTP_UPGRADE_REQUIRED(426, "Upgrade Required"),
    /**
     * 428 Precondition Required.
     */
    HTTP_PRECONDITION_REQUIRED(428, "Precondition Required"),
    /**
     * 429 Too Many Requests.
     */
    HTTP_TOO_MANY_REQUESTS(429, "Too Many Requests"),
    /**
     * 431 Request Header Fields Too Large.
     */
    HTTP_HEADER_FIELDS_TOO_LARGE(431, "Request Header Fields Too Large"),
    /**
     * 451 Unavailable For Legal Reasons.
     */
    HTTP_UNAVAILABLE_FOR_LEGAL_REASONS(451, "Unavailable For Legal Reasons"),

    /* 5XX: server error */

    /**
     * 500 Internal Server Error.
     */
    HTTP_INTERNAL_ERROR(500, "Internal Server Error"),
    /**
     * 501 Not Implemented.
     */
    HTTP_NOT_IMPLEMENTED(501, "Not Implemented"),
    /**
     * 502 Bad Gateway.
     */
    HTTP_BAD_GATEWAY(502, "Bad Gateway"),
    /**
     * 503 Service Unavailable.
     */
    HTTP_UNAVAILABLE(503, "Service Unavailable"),
    /**
     * 504 Gateway Timeout.
     */
    HTTP_GATEWAY_TIMEOUT(504, "Gateway Timeout"),
    /**
     * 505 HTTP Version Not Supported.
     */
    HTTP_VERSION(505, "HTTP Version Not Supported"),
    /**
     * 506 Variant Also Negotiates.
     */
    HTTP_VARIANT_NEGOTIATES(506, "Variant Also Negotiates"),
    /**
     * 507 Insufficient Storage.
     */
    HTTP_INSUFFICIENT_STORAGE(507, "Insufficient Storage"),
    /**
     * 508 Loop Detected.
     */
    HTTP_LOOP_DETECTED(508, "Loop Detected"),
    /**
     * 510 Not Extended.
     */
    HTTP_NOT_EXTENDED(510, "Not Extended"),
    /**
     * 511 Network Authentication Required.
     */
    HTTP_NETWORK_AUTHENTICATION_REQUIRED(511, "Network Authentication Required");

    private final int statusCode;
    private final String reason;

    HttpStatus(int statusCode, String reason) {
        this.statusCode = statusCode;
        this.reason = reason;
    }

    /**
     * The status of a code, if the code has a name. A server may answer with any code, so what reports a response
     * uses this, not {@link #valueOf(int)}.
     *
     * @param statusCode the code
     * @return the status, or empty for a code that has no name
     */
    public static Optional<HttpStatus> find(int statusCode) {
        for (HttpStatus value : values()) {
            if (value.statusCode == statusCode) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    /**
     * The status of a code.
     *
     * @param statusCode the code
     * @return the status
     * @throws IllegalStateException if the code has no name
     */
    public static HttpStatus valueOf(int statusCode) {
        return find(statusCode).orElseThrow(() -> new IllegalStateException("HttpStatusCode is not supported: " + statusCode));
    }

    /**
     * The status code.
     *
     * @return the code
     */
    public int code() {
        return statusCode;
    }

    /**
     * The reason phrase.
     *
     * @return the reason phrase
     */
    public String reason() {
        return reason;
    }
}
