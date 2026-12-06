package dev.mobilecodex.app.core.hostproof;

/**
 * Verification failure. The {@link Kind} tells the caller how to react.
 */
public final class ProofException extends Exception {

    public enum Kind {
        MALFORMED,
        INVALID_SIGNATURE,
        EXPIRED,
        WRONG_EPOCH,
        REPLAY,
        UNAUTHORIZED_ENROLLMENT
    }

    private final Kind kind;

    public ProofException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public ProofException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
