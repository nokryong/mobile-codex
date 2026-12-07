package dev.mobilecodex.app.core.hostproof;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

/**
 * Immutable signed request. The wire/parser creates the record; the verifier
 * enforces sizes, canonical field binding, expiry, nonce uniqueness and the
 * ECDSA signature.
 *
 * <p>New fields bind a strict boolean {@code fullPhoneControl} flag and a
 * 32-byte SHA-256 prompt digest to the signed request. {@link HostTaskAuthorization}
 * accepts only {@code fullPhoneControl=false}.
 */
public record Proof(
        int protocolVersion,
        String action,
        String deviceEnrollmentId,
        byte[] challenge,
        byte[] nonce,
        boolean fullPhoneControl,
        byte[] promptDigest,
        long expiryEpochMillis,
        byte[] signature
) {

    public static final int MAX_ACTION_BYTES = 64;
    public static final int MAX_ENROLLMENT_ID_BYTES = 128;
    public static final int CHALLENGE_BYTES = 32;
    public static final int NONCE_BYTES = 32;
    public static final int PROMPT_DIGEST_BYTES = 32;
    public static final int MAX_SIGNATURE_BYTES = 256;

    /**
     * Defensive clone of all byte arrays on construction so the signed
     * canonical bytes cannot diverge from the arrays seen by validation
     * through caller-side mutation.
     */
    public Proof {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(deviceEnrollmentId, "deviceEnrollmentId");
        Objects.requireNonNull(challenge, "challenge");
        Objects.requireNonNull(nonce, "nonce");
        Objects.requireNonNull(promptDigest, "promptDigest");
        Objects.requireNonNull(signature, "signature");
        challenge = challenge.clone();
        nonce = nonce.clone();
        promptDigest = promptDigest.clone();
        signature = signature.clone();
    }

    /**
     * Canonical bytes that are actually signed. The format is unambiguous
     * because action and enrollment IDs are constrained to never contain a
     * newline, and binary fields are base64-encoded.
     */
    public byte[] canonicalBytes() {
        StringBuilder sb = new StringBuilder(384);
        sb.append(protocolVersion).append('\n');
        sb.append(action).append('\n');
        sb.append(deviceEnrollmentId).append('\n');
        sb.append(Base64.getEncoder().encodeToString(challenge)).append('\n');
        sb.append(Base64.getEncoder().encodeToString(nonce)).append('\n');
        sb.append(fullPhoneControl ? '1' : '0').append('\n');
        sb.append(Base64.getEncoder().encodeToString(promptDigest)).append('\n');
        sb.append(expiryEpochMillis).append('\n');
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
