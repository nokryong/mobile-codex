package dev.mobilecodex.app.core.hostproof;

/**
 * Result of a successful verification. The caller may use this to arm a
 * session, stop it, or bind a queued action, but only after checking the
 * action against the current consent state.
 */
public record VerifiedProof(
        String deviceEnrollmentId,
        String action,
        byte[] challenge,
        boolean fullPhoneControl,
        byte[] promptDigest,
        long expiryEpochMillis
) {
    /**
     * Defensive clone so callers cannot mutate the verified proof fields.
     */
    public VerifiedProof {
        challenge = challenge.clone();
        promptDigest = promptDigest.clone();
    }
}
