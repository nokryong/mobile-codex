package dev.mobilecodex.app.core.hostproof;

import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** The public portion of a paired development host. Private keys never enter the app. */
public record HostEnrollment(ECPublicKey publicKey, String canonicalKey, String fingerprint) {
    public static HostEnrollment parse(String input) throws GeneralSecurityException {
        String encoded = input.strip();
        if (encoded.isEmpty() || encoded.length() > 256) throw new GeneralSecurityException("Invalid public key");
        byte[] der;
        try { der = Base64.getDecoder().decode(encoded); }
        catch (IllegalArgumentException invalid) { throw new GeneralSecurityException("Invalid public key", invalid); }
        if (!(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der)) instanceof ECPublicKey ec))
            throw new GeneralSecurityException("Expected an EC key");
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec expected = params.getParameterSpec(ECParameterSpec.class);
        ECParameterSpec actual = ec.getParams();
        if (actual == null || !actual.getCurve().equals(expected.getCurve())
                || !actual.getGenerator().equals(expected.getGenerator())
                || !actual.getOrder().equals(expected.getOrder())
                || actual.getCofactor() != expected.getCofactor()) {
            throw new GeneralSecurityException("Expected a P-256 key");
        }
        byte[] canonical = ec.getEncoded();
        String hash = Base64.getEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(canonical));
        return new HostEnrollment(ec, Base64.getEncoder().encodeToString(canonical), "SHA256:" + hash);
    }
}
