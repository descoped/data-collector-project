package io.descoped.dc.testkit.contract;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The private scalar of the contract's key is read for as JOSE writes it: 32 bytes, big-endian, whatever length Java's
 * signed BigInteger gives it.
 */
class ContractKeyTest {

    @Test
    void thatAScalarWithASignByteLosesIt() {
        byte[] d = new byte[32];
        Arrays.fill(d, (byte) 0xff);
        byte[] signed = new BigInteger(1, d).toByteArray();
        assertEquals(33, signed.length);
        assertArrayEquals(d, ContractKey.scalar(signed));
    }

    @Test
    void thatAShortScalarIsPaddedWithZerosInFront() {
        byte[] scalar = ContractKey.scalar(BigInteger.valueOf(0x0102).toByteArray());
        assertEquals(32, scalar.length);
        assertEquals(1, scalar[30]);
        assertEquals(2, scalar[31]);
        assertArrayEquals(new byte[30], Arrays.copyOf(scalar, 30));
    }

    @Test
    void thatTheSecretsOfAKeyHoldItsScalarAsJoseWritesIt() {
        ContractKey key = new ContractKey("marker");
        assertEquals(6, key.secrets().size());
        assertEquals(64, key.secrets().get(3).length(), "32 bytes in hex");
        assertEquals(44, key.secrets().get(4).length(), "32 bytes in Base64url with padding");
        assertEquals(43, key.secrets().get(5).length(), "32 bytes in Base64url without padding");
    }
}
