/**
 * The records of the words of the {@code auth} feature: the logins a specification declares, by requests, by
 * {@code oauth} (its grant, client proof, audience, token binding and profile) and from a journey. The sealed root
 * {@link io.descoped.dc.api.model.Login} permits them. A login builds on {@code api}: a login's request is an
 * {@code api} request.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.model.auth;
