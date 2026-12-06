package dev.mobilecodex.app.core.hostproof;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.Before;
import org.junit.Test;

/** A paired host can submit signed tasks but can never obtain phone control. */
public class HostTaskAuthorizationTest {
    private static final String ENROLLMENT = "phone-enrollment";
    private static final String PROMPT = "Run the unit tests";

    private static final class MutableClock extends Clock {
        long now = 1_800_000_000_000L;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        @Override public long millis() { return now; }
    }

    private final MutableClock clock = new MutableClock();
    private final SecureRandom random = new SecureRandom();
    private KeyPair trusted;
    private HostTaskAuthorization gate;

    @Before public void setUp() throws Exception {
        trusted = keyPair();
        gate = new HostTaskAuthorization((ECPublicKey) trusted.getPublic(), ENROLLMENT, clock);
    }

    private static KeyPair keyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private byte[] sign(KeyPair key, HostTaskAuthorization.Challenge challenge, String prompt, boolean fullPhoneControl)
            throws Exception {
        byte[] nonce = new byte[Proof.NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(prompt.getBytes(StandardCharsets.UTF_8));
        Proof unsigned = new Proof(1, "SUBMIT_TASK", ENROLLMENT, challenge.bytes(), nonce,
                fullPhoneControl, digest, challenge.expiryMs(), new byte[0]);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key.getPrivate());
        signer.update(unsigned.canonicalBytes());
        return ProofParser.encode(new Proof(1, "SUBMIT_TASK", ENROLLMENT, challenge.bytes(), nonce,
                fullPhoneControl, digest, challenge.expiryMs(), signer.sign()));
    }

    private ProofException.Kind rejection(byte[] proof, String prompt) {
        try {
            gate.authorize(proof, prompt);
            fail("proof must be rejected");
            return null;
        } catch (ProofException rejected) {
            return rejected.kind();
        }
    }

    @Test public void validlySignedPhoneControlRequestIsNeverAuthorized() throws Exception {
        var challenge = gate.issueChallenge();
        assertEquals(ProofException.Kind.MALFORMED, rejection(sign(trusted, challenge, PROMPT, true), PROMPT));
        // The refusal does not consume the challenge: an ordinary signed task still works.
        gate.authorize(sign(trusted, challenge, PROMPT, false), PROMPT);
    }

    @Test public void phoneControlFlagCannotBeAddedToASignedTask() throws Exception {
        var challenge = gate.issueChallenge();
        Proof signed = ProofParser.parse(sign(trusted, challenge, PROMPT, false));
        Proof escalated = new Proof(signed.protocolVersion(), signed.action(), signed.deviceEnrollmentId(),
                signed.challenge(), signed.nonce(), true, signed.promptDigest(), signed.expiryEpochMillis(), signed.signature());
        assertNotNull(rejection(ProofParser.encode(escalated), PROMPT));
        gate.authorize(ProofParser.encode(signed), PROMPT);
    }

    @Test public void signedTaskSubmissionIsAuthenticated() throws Exception {
        var challenge = gate.issueChallenge();
        assertEquals(ProofException.Kind.INVALID_SIGNATURE, rejection(sign(keyPair(), challenge, PROMPT, false), PROMPT));
        assertEquals(ProofException.Kind.MALFORMED, rejection(sign(trusted, challenge, PROMPT, false), "A different prompt"));
        gate.authorize(sign(trusted, challenge, PROMPT, false), PROMPT);
    }

    @Test public void acceptedChallengeCannotBeReplayed() throws Exception {
        var challenge = gate.issueChallenge();
        byte[] proof = sign(trusted, challenge, PROMPT, false);
        gate.authorize(proof, PROMPT);
        assertEquals(ProofException.Kind.WRONG_EPOCH, rejection(proof, PROMPT));
        assertEquals(ProofException.Kind.WRONG_EPOCH, rejection(sign(trusted, challenge, PROMPT, false), PROMPT));
    }

    @Test public void expiredChallengeIsRejected() throws Exception {
        var challenge = gate.issueChallenge();
        byte[] proof = sign(trusted, challenge, PROMPT, false);
        clock.now = challenge.expiryMs();
        assertEquals(ProofException.Kind.WRONG_EPOCH, rejection(proof, PROMPT));
    }

    @Test public void stopRevokesTheChallengeAndANewOneDoesNotReviveOldProofs() throws Exception {
        var challenge = gate.issueChallenge();
        byte[] proof = sign(trusted, challenge, PROMPT, false);
        gate.revoke();
        assertEquals(ProofException.Kind.WRONG_EPOCH, rejection(proof, PROMPT));
        gate.issueChallenge();
        assertEquals(ProofException.Kind.WRONG_EPOCH, rejection(proof, PROMPT));
    }
}
