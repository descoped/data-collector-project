package io.descoped.dc.api.model;

import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;

import java.util.List;

/**
 * A login, a word of the feature {@code auth}: what gives the requests that name it by its id the credentials a source
 * asks for, its session. A login is one of three kinds: a login by requests ({@link RequestLogin}), whose requests and
 * headers the text writes, a standard OAuth 2.0 login ({@link OAuthLogin}), whose requests and header dc makes, and a
 * login from a journey ({@link JourneyLogin}), whose session is the cookies the journey's browser ends with.
 * Its session goes only to the origin of the source's URL and to the origins it lists: a request that names it and goes
 * to any other origin fails before it is sent.
 */
public sealed interface Login permits RequestLogin, OAuthLogin, JourneyLogin {

    /**
     * The login's id, by which a request names it.
     *
     * @return the id
     */
    String id();

    /**
     * The origins beside the source's that its session may go to, each a scheme, a host and an optional port, which
     * the specification's parameters fill in, in the order written.
     *
     * @return the origins
     */
    List<Value> origins();
}
