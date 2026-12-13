/**
 * The logins of the language's {@code auth} feature, as a run runs them ({@link io.descoped.dc.core.auth.Logins}): a
 * login by requests, with the cookies its own answers set ({@link io.descoped.dc.core.auth.LoginCookies}); an
 * {@code oauth} login, its grant and client assertion signed ({@link io.descoped.dc.core.auth.GrantSigner}) and posted
 * as a strictly encoded form ({@link io.descoped.dc.core.auth.FormEncoding}), its token bound with DPoP
 * ({@link io.descoped.dc.core.auth.Dpop}), and of the authorization code grant its ID token checked
 * ({@link io.descoped.dc.core.auth.IdTokens}); and a login from a journey, whose session a journey in a browser gives.
 * The request sender asks for a login's session through {@link io.descoped.dc.core.engine.LoginSessions}, so the
 * engine names no class of it; it takes from {@code engine} (the requests), {@code credential} and {@code limits}
 * (the renewals of a refresh token). Only {@code ModelEngine}, which puts a run together in {@code executor}, and the
 * journey in a browser name it. Not exported.
 */
package io.descoped.dc.core.auth;
