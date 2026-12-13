package io.descoped.dc.core.engine;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the requests of a run ask of its logins: the session of the login a request names, and that login run again
 * when a request sent with its session is refused with {@code 401}. The logins of the language's {@code auth} feature
 * ({@code Logins}, in {@code auth}) give them, so the request sender names no class of the feature.
 */
public interface LoginSessions {

    /**
     * The header a request carries its DPoP proof in (RFC 9449).
     */
    String DPOP_HEADER = "DPoP";

    /**
     * The header a server gives a DPoP nonce in (RFC 9449 8 and 9).
     */
    String DPOP_NONCE_HEADER = "DPoP-Nonce";

    /**
     * The session of a login, running the login first when it has not run or its session expired.
     *
     * @param id     the login's id
     * @param sender what sends its requests
     * @return the session
     * @throws RuntimeException the failure of the login
     */
    Session session(String id, RequestSender sender);

    /**
     * Runs a login again after a request sent with its session was refused with {@code 401}, unless another request
     * renewed it since.
     *
     * @param id     the login's id
     * @param stale  the session the request was sent with, one this gave
     * @param sender what sends its requests
     * @return the session to send the request with again
     * @throws RuntimeException the failure of the login
     */
    Session renew(String id, Session stale, RequestSender sender);

    /**
     * Whether a request renews its login when it is answered {@code 401}: not in a dry run.
     *
     * @return {@code true} in a run
     */
    boolean renews();

    /**
     * What a login gave, as a request sends it: its headers, its cookies, and of a login with {@code bind dpop}, a new
     * proof for each attempt.
     */
    interface Session {

        /**
         * The headers, filled in.
         *
         * @return the headers, by name
         */
        Map<String, List<String>> headers();

        /**
         * The names of the secrets the headers read, which go with them: a request sent with them is checked against
         * the origins they are bound to.
         *
         * @return the names
         */
        Set<String> secrets();

        /**
         * The {@code Cookie} header of a request with the session.
         *
         * @param url the URL of the request
         * @return the header's value, or {@code null} when no cookie goes there
         */
        String cookie(String url);

        /**
         * Whether the session's token is bound with DPoP, so that each attempt carries a new proof.
         *
         * @return {@code true} when it is
         */
        boolean bound();

        /**
         * A new DPoP proof for an attempt of a request with the session, bound to its access token.
         *
         * @param method the method
         * @param url    the URL
         * @return the proof
         */
        String proof(String method, String url);

        /**
         * Keeps the DPoP nonce a server gave for the origin of a URL, which the next proof to that origin carries; a
         * nonce that is not one is not kept.
         *
         * @param url   the URL of the request the answer is to
         * @param nonce the value of {@value LoginSessions#DPOP_NONCE_HEADER}
         * @return whether it was kept
         */
        boolean nonce(String url, String nonce);
    }

    /**
     * The cookies of a login by requests: those its own answers set, each sent where its rules and the login's origins
     * allow.
     */
    interface Cookies {

        /**
         * Keeps the cookies an answer sets.
         *
         * @param url     the URL of the request
         * @param headers the {@code Set-Cookie} headers of the answer
         * @param now     the time now
         */
        void take(String url, List<String> headers, Instant now);

        /**
         * The {@code Cookie} header of a request.
         *
         * @param url the URL of the request
         * @param now the time now
         * @return the header's value, or {@code null} when none goes
         */
        String header(String url, Instant now);
    }
}
