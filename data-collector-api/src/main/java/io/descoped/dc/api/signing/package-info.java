/**
 * The service interface through which a deployment gives specifications signers of requests of its own:
 * {@link io.descoped.dc.api.signing.SignerProvider}, each signer a {@link io.descoped.dc.api.signing.ProvidedSigner}:
 * what it does, takes and adds, and its {@link io.descoped.dc.api.signing.RequestSigner}, which is given the
 * {@link io.descoped.dc.api.signing.SignedRequest}. The engine, which calls them, is in data-collector-core.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.signing;
