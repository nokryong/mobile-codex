package dev.mobilecodex.app.core.hostproof;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.time.Clock;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Verifies a phone-signed proof before the engine acts on it.
 *
 * <p>Each verifier instance is bound to one enrolled phone public key and one
 * enrollment ID. It checks size limits, canonical signed fields, expiry bounds,
 * and single-use nonce consumption before returning a {@link VerifiedProof}.
 */
public final class ProofVerifier {

    private static final Pattern ACTION_PATTERN = Pattern.compile("^[A-Z][A-Z_0-9]{0,63}$");
    private static final Pattern ENROLLMENT_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,128}$");

    private final PublicKey enrolledPublicKey;
    private final String expectedEnrollmentId;
    private final NonceStore nonceStore;
    private final Clock clock;
    private final int protocolVersion;
    private final long maxFutureSkewMillis;

    public ProofVerifier(PublicKey enrolledPublicKey,
                         String expectedEnrollmentId,
                         NonceStore nonceStore,
                         Clock clock,
                         int protocolVersion,
                         long maxFutureSkewMillis) {
        this.enrolledPublicKey = Objects.requireNonNull(enrolledPublicKey, "enrolledPublicKey");
        this.expectedEnrollmentId = Objects.requireNonNull(expectedEnrollmentId, "expectedEnrollmentId");
        this.nonceStore = Objects.requireNonNull(nonceStore, "nonceStore");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.protocolVersion = protocolVersion;
        this.maxFutureSkewMillis = maxFutureSkewMillis;
    }

    public VerifiedProof verify(Proof proof) throws ProofException {
        validateSizesAndShapes(proof);
        validateEnrollment(proof);
        validateExpiry(proof.expiryEpochMillis());
        verifySignature(proof);
        consumeNonce(proof.nonce());
        return new VerifiedProof(
                proof.deviceEnrollmentId(),
                proof.action(),
                proof.challenge(),
                proof.fullPhoneControl(),
                proof.promptDigest(),
                proof.expiryEpochMillis()
        );
    }

    private void validateSizesAndShapes(Proof proof) throws ProofException {
        if (proof.protocolVersion() != protocolVersion) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "unsupported protocol version: " + proof.protocolVersion());
        }
        if (!ACTION_PATTERN.matcher(proof.action()).matches()) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "action format or length invalid: " + proof.action());
        }
        if (!ENROLLMENT_PATTERN.matcher(proof.deviceEnrollmentId()).matches()) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "enrollment ID format invalid: " + proof.deviceEnrollmentId());
        }
        if (proof.action().getBytes(StandardCharsets.UTF_8).length > Proof.MAX_ACTION_BYTES) {
            throw new ProofException(ProofException.Kind.MALFORMED, "action too long");
        }
        if (proof.deviceEnrollmentId().getBytes(StandardCharsets.UTF_8).length > Proof.MAX_ENROLLMENT_ID_BYTES) {
            throw new ProofException(ProofException.Kind.MALFORMED, "enrollment ID too long");
        }
        if (proof.challenge().length != Proof.CHALLENGE_BYTES) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "challenge must be " + Proof.CHALLENGE_BYTES + " bytes");
        }
        if (proof.nonce().length != Proof.NONCE_BYTES) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "nonce must be " + Proof.NONCE_BYTES + " bytes");
        }
        if (proof.promptDigest().length != Proof.PROMPT_DIGEST_BYTES) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "prompt digest must be " + Proof.PROMPT_DIGEST_BYTES + " bytes");
        }
        if (proof.signature().length == 0 || proof.signature().length > Proof.MAX_SIGNATURE_BYTES) {
            throw new ProofException(ProofException.Kind.MALFORMED, "signature length invalid");
        }
    }

    private void validateEnrollment(Proof proof) throws ProofException {
        if (!expectedEnrollmentId.equals(proof.deviceEnrollmentId())) {
            throw new ProofException(ProofException.Kind.UNAUTHORIZED_ENROLLMENT,
                    "enrollment ID mismatch: " + proof.deviceEnrollmentId());
        }
    }

    private void validateExpiry(long expiryEpochMillis) throws ProofException {
        long now = clock.millis();
        if (expiryEpochMillis <= now) {
            throw new ProofException(ProofException.Kind.EXPIRED,
                    "expiry " + expiryEpochMillis + " is not after now " + now);
        }
        if (expiryEpochMillis > now + maxFutureSkewMillis) {
            throw new ProofException(ProofException.Kind.WRONG_EPOCH,
                    "expiry " + expiryEpochMillis + " is beyond accepted future skew");
        }
    }

    private void verifySignature(Proof proof) throws ProofException {
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(enrolledPublicKey);
            verifier.update(proof.canonicalBytes());
            if (!verifier.verify(proof.signature())) {
                throw new ProofException(ProofException.Kind.INVALID_SIGNATURE,
                        "signature verification failed");
            }
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new ProofException(ProofException.Kind.INVALID_SIGNATURE,
                    "signature init error", e);
        } catch (SignatureException e) {
            throw new ProofException(ProofException.Kind.INVALID_SIGNATURE,
                    "signature processing error", e);
        }
    }

    private void consumeNonce(byte[] nonce) throws ProofException {
        if (!nonceStore.tryConsume(nonce)) {
            throw new ProofException(ProofException.Kind.REPLAY,
                    "nonce already consumed");
        }
    }
}
