/**
 * Client certificates of the engine: loads certificate bundles (PEM or PKCS#12) from a directory or a
 * {@link io.descoped.dc.core.security.BusinessSSLResource}, such as the bundle a secrets provider holds
 * ({@link io.descoped.dc.core.security.SecretManagerSSLResource}), into SSL contexts; and the masking of secret header
 * names, URLs and bodies in what reaches a log, a message or a manifest ({@link io.descoped.dc.core.security.Masking}).
 */
package io.descoped.dc.core.security;
