package io.descoped.dc.core.engine;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A DPoP proof as dc makes it, given a method, a URL and a token as the engine gives them (RFC 9449 4.2).
 */
class DpopTest {

    // htu is the URL without its query and fragment, its scheme and host in lower case, the scheme's own port left
    // out
    @Test
    void htuHasNoQueryNoFragmentAndNoDefaultPort() {
        assertEquals("https://api.test/items", Dpop.htu("https://API.test:443/items?page=2#top"));
        assertEquals("https://api.test:8443/", Dpop.htu("https://api.test:8443"));
        assertEquals("http://api.test/a%20b", Dpop.htu("http://api.test:80/a%20b?x"));
    }

    // a proof is signed with ES256 by a key whose public part is in its header, holds a new jti each time, and ath for
    // a resource; a nonce the origin gave goes with the next proof to that origin alone, and one that is not a nonce
    // is not kept
    @Test
    void aProofIsNewEachTimeAndCarriesTheOriginsNonce() throws Exception {
        Dpop dpop = Dpop.make();
        SignedJWT first = SignedJWT.parse(dpop.proof("GET", "https://api.test/items?x=1", "token-1"));
        SignedJWT second = SignedJWT.parse(dpop.proof("GET", "https://api.test/items?x=1", "token-1"));
        ECKey key = (ECKey) first.getHeader().getJWK();
        assertFalse(key.isPrivate());
        assertTrue(first.verify(new ECDSAVerifier(key)));
        assertEquals("dpop+jwt", first.getHeader().getType().getType());
        assertNotEquals(first.getJWTClaimsSet().getJWTID(), second.getJWTClaimsSet().getJWTID());
        assertEquals(Dpop.ath("token-1"), first.getJWTClaimsSet().getClaim("ath"));
        assertNull(SignedJWT.parse(dpop.proof("POST", "https://issuer.test/token", null)).getJWTClaimsSet()
                .getClaim("ath"));

        assertTrue(dpop.nonce("https://api.test/other", "n-1"));
        assertFalse(dpop.nonce("https://api.test/other", "not a nonce"));
        assertEquals("n-1", SignedJWT.parse(dpop.proof("GET", "https://api.test/items", "token-1"))
                .getJWTClaimsSet().getClaim("nonce"));
        assertNull(SignedJWT.parse(dpop.proof("POST", "https://issuer.test/token", null)).getJWTClaimsSet()
                .getClaim("nonce"), "another origin's nonce");
        assertEquals("Dpop[ES256]", dpop.toString());
    }
}
