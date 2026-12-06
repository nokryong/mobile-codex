package dev.mobilecodex.app.core.hostproof;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

/** Validates one host submission against a short-lived, one-use challenge. */
public final class HostTaskAuthorization {
    private static final int VERSION = 1;
    private static final long LIFETIME_MS = 30_000;
    private static final String ACTION = "SUBMIT_TASK";

    private final ECPublicKey hostKey;
    private final String enrollmentId;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private byte[] challenge;
    private long deadline;

    public HostTaskAuthorization(ECPublicKey hostKey, String enrollmentId, Clock clock) {
        this.hostKey = hostKey;
        this.enrollmentId = enrollmentId;
        this.clock = clock;
    }

    public record Challenge(String enrollmentId, byte[] bytes, long expiryMs) {
        public Challenge { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    public synchronized Challenge issueChallenge() {
        challenge = new byte[Proof.CHALLENGE_BYTES];
        random.nextBytes(challenge);
        deadline = clock.millis() + LIFETIME_MS;
        return new Challenge(enrollmentId, challenge, deadline);
    }

    public synchronized void revoke() {
        challenge = null;
        deadline = 0;
    }

    public synchronized boolean authorize(byte[] proofBytes, String prompt) throws ProofException {
        return authorize(ProofParser.parse(proofBytes), prompt);
    }

    public synchronized boolean authorize(byte[] proofBytes, String prompt, boolean requestedFullControl)
            throws ProofException {
        Proof proof = ProofParser.parse(proofBytes);
        if (proof.fullPhoneControl() != requestedFullControl)
            throw new ProofException(ProofException.Kind.MALFORMED, "control mode mismatch");
        return authorize(proof, prompt);
    }

    private boolean authorize(Proof proof, String prompt) throws ProofException {
        if (challenge == null || clock.millis() >= deadline
                || proof.expiryEpochMillis() > deadline
                || !MessageDigest.isEqual(challenge, proof.challenge())) {
            throw new ProofException(ProofException.Kind.WRONG_EPOCH, "challenge unavailable");
        }
        if (!ACTION.equals(proof.action())
                || !MessageDigest.isEqual(promptHash(prompt), proof.promptDigest())) {
            throw new ProofException(ProofException.Kind.MALFORMED, "task binding mismatch");
        }
        // The entire challenge is retired on acceptance. No live nonce ledger accumulates.
        ProofVerifier verifier = new ProofVerifier(hostKey, enrollmentId, new NonceStore(),
                clock, VERSION, LIFETIME_MS);
        boolean fullPhoneControl = verifier.verify(proof).fullPhoneControl();
        revoke();
        return fullPhoneControl;
    }

    private static byte[] promptHash(String prompt) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(prompt.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
