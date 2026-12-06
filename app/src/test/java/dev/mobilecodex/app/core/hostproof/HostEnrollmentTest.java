package dev.mobilecodex.app.core.hostproof;

import static org.junit.Assert.*;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import org.junit.Test;

public class HostEnrollmentTest {
    private static String key(String curve) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec(curve));
        return Base64.getEncoder().encodeToString(generator.generateKeyPair().getPublic().getEncoded());
    }

    @Test public void displaysStableFingerprintOfCanonicalPublicKey() throws Exception {
        String publicKey = key("secp256r1");
        HostEnrollment enrollment = HostEnrollment.parse(" " + publicKey + "\n");
        assertEquals(publicKey, enrollment.canonicalKey());
        assertEquals(enrollment.fingerprint(), HostEnrollment.parse(publicKey).fingerprint());
        assertTrue(enrollment.fingerprint().startsWith("SHA256:"));
        assertNotEquals(enrollment.fingerprint(), HostEnrollment.parse(key("secp256r1")).fingerprint());
    }

    @Test public void rejectsOtherCurvesAndInvalidInput() throws Exception {
        assertThrows(GeneralSecurityException.class, () -> HostEnrollment.parse(key("secp384r1")));
        assertThrows(GeneralSecurityException.class, () -> HostEnrollment.parse("not a certificate"));
        assertThrows(GeneralSecurityException.class, () -> HostEnrollment.parse("A".repeat(257)));
    }
}
