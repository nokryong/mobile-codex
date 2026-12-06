import dev.mobilecodex.app.core.hostproof.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;

public final class HostTaskAuthorizationSmoke {
    public static void main(String[] args) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair trusted = generator.generateKeyPair();
        KeyPair untrusted = generator.generateKeyPair();
        Clock clock = Clock.systemUTC();
        HostTaskAuthorization gate = new HostTaskAuthorization((ECPublicKey) trusted.getPublic(), "lab-single-device", clock);
        byte[] nonce = new byte[32];
        new SecureRandom().nextBytes(nonce);
        byte[] promptHash = MessageDigest.getInstance("SHA-256").digest("smoke".getBytes(StandardCharsets.UTF_8));

        byte[] challenge = gate.issueChallenge().bytes();
        Proof original = sign(trusted, challenge, nonce, promptHash, true, clock.millis() + 5000);
        Proof altered = new Proof(1, "SUBMIT_TASK", "lab-single-device", challenge,
                nonce, false, promptHash, original.expiryEpochMillis(), original.signature());
        reject(gate, ProofParser.encode(altered), "smoke");
        reject(gate, ProofParser.encode(original), "changed");
        reject(gate, ProofParser.encode(sign(untrusted, challenge, nonce, promptHash, true, clock.millis() + 5000)), "smoke");
        try {
            gate.authorize(ProofParser.encode(original), "smoke", false);
            throw new AssertionError("mismatched envelope flag accepted");
        } catch (ProofException expected) {
            if (expected.kind() != ProofException.Kind.MALFORMED) throw expected;
        }
        if (!gate.authorize(ProofParser.encode(original), "smoke", true)) throw new AssertionError("true flag lost");
        reject(gate, ProofParser.encode(original), "smoke");

        challenge = gate.issueChallenge().bytes();
        Proof passive = sign(trusted, challenge, nonce, promptHash, false, clock.millis() + 5000);
        if (gate.authorize(ProofParser.encode(passive), "smoke")) throw new AssertionError("false flag elevated");
        challenge = gate.issueChallenge().bytes();
        Proof stopped = sign(trusted, challenge, nonce, promptHash, true, clock.millis() + 5000);
        gate.revoke();
        reject(gate, ProofParser.encode(stopped), "smoke");
        gate.issueChallenge();
        reject(gate, ProofParser.encode(stopped), "smoke");
        System.out.println("PASS: 9 Android verifier assertions");
    }

    private static Proof sign(KeyPair pair, byte[] challenge, byte[] nonce, byte[] digest,
            boolean fullControl, long deadline) throws Exception {
        Proof unsigned = new Proof(1, "SUBMIT_TASK", "lab-single-device", challenge, nonce,
                fullControl, digest, deadline, new byte[0]);
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(pair.getPrivate());
        s.update(unsigned.canonicalBytes());
        return new Proof(1, "SUBMIT_TASK", "lab-single-device", challenge, nonce,
                fullControl, digest, deadline, s.sign());
    }

    private static void reject(HostTaskAuthorization gate, byte[] wire, String prompt) throws Exception {
        try {
            gate.authorize(wire, prompt);
            throw new AssertionError("invalid request accepted");
        } catch (ProofException expected) {
            // Expected for tamper, replay, revoked or wrong challenge.
        }
    }
}
