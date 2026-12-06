package dev.mobilecodex.app.core.hostproof;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Strict binary parser/encoder for the wire proof. Length-prefixed fields
 * enforce the same size limits the verifier checks. The boolean flag is
 * restricted to the values 0 and 1.
 *
 * <p>Wire format (big-endian):
 * <pre>
 *   version         1 byte
 *   action-len      1 byte
 *   action          action-len bytes (UTF-8)
 *   enrollment-len  1 byte
 *   enrollment ID   enrollment-len bytes (UTF-8)
 *   challenge-len   1 byte (must be CHALLENGE_BYTES)
 *   challenge       challenge-len bytes
 *   nonce-len       1 byte (must be NONCE_BYTES)
 *   nonce           nonce-len bytes
 *   fullPhoneControl 1 byte (must be 0 or 1)
 *   digest-len      1 byte (must be PROMPT_DIGEST_BYTES)
 *   promptDigest    digest-len bytes
 *   expiry          8 bytes signed long
 *   sig-len         2 bytes unsigned short
 *   signature       sig-len bytes
 * </pre>
 */
public final class ProofParser {

    private ProofParser() {
    }

    public static Proof parse(byte[] wire) throws ProofException {
        if (wire == null) {
            throw new ProofException(ProofException.Kind.MALFORMED, "null wire");
        }
        if (wire.length > 1024) {
            throw new ProofException(ProofException.Kind.MALFORMED, "wire too large");
        }
        try {
            ByteBuffer buf = ByteBuffer.wrap(wire).order(ByteOrder.BIG_ENDIAN);
            int version = buf.get() & 0xFF;
            String action = readString(buf, Proof.MAX_ACTION_BYTES);
            String enrollmentId = readString(buf, Proof.MAX_ENROLLMENT_ID_BYTES);
            byte[] challenge = readFixedBytes(buf, Proof.CHALLENGE_BYTES);
            byte[] nonce = readFixedBytes(buf, Proof.NONCE_BYTES);
            boolean fullPhoneControl = readBoolean(buf);
            byte[] promptDigest = readFixedBytes(buf, Proof.PROMPT_DIGEST_BYTES);
            long expiry = buf.getLong();
            byte[] signature = readVariableBytes(buf, Proof.MAX_SIGNATURE_BYTES);
            if (buf.hasRemaining()) {
                throw new ProofException(ProofException.Kind.MALFORMED, "trailing bytes");
            }
            return new Proof(version, action, enrollmentId, challenge, nonce,
                    fullPhoneControl, promptDigest, expiry, signature);
        } catch (BufferUnderflowException e) {
            throw new ProofException(ProofException.Kind.MALFORMED, "incomplete wire", e);
        }
    }

    public static byte[] encode(Proof proof) {
        byte[] actionBytes = proof.action().getBytes(StandardCharsets.UTF_8);
        byte[] enrollmentBytes = proof.deviceEnrollmentId().getBytes(StandardCharsets.UTF_8);
        int size = 1 + 1 + actionBytes.length
                + 1 + enrollmentBytes.length
                + 1 + proof.challenge().length
                + 1 + proof.nonce().length
                + 1 // fullPhoneControl
                + 1 + proof.promptDigest().length
                + 8 + 2 + proof.signature().length;
        ByteBuffer buf = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        buf.put((byte) proof.protocolVersion());
        buf.put((byte) actionBytes.length);
        buf.put(actionBytes);
        buf.put((byte) enrollmentBytes.length);
        buf.put(enrollmentBytes);
        buf.put((byte) proof.challenge().length);
        buf.put(proof.challenge());
        buf.put((byte) proof.nonce().length);
        buf.put(proof.nonce());
        buf.put(proof.fullPhoneControl() ? (byte) 1 : (byte) 0);
        buf.put((byte) proof.promptDigest().length);
        buf.put(proof.promptDigest());
        buf.putLong(proof.expiryEpochMillis());
        buf.putShort((short) proof.signature().length);
        buf.put(proof.signature());
        return buf.array();
    }

    private static String readString(ByteBuffer buf, int maxBytes) throws ProofException {
        int len = buf.get() & 0xFF;
        if (len > maxBytes) {
            throw new ProofException(ProofException.Kind.MALFORMED, "string field too long");
        }
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static boolean readBoolean(ByteBuffer buf) throws ProofException {
        int b = buf.get() & 0xFF;
        if (b == 0) {
            return false;
        }
        if (b == 1) {
            return true;
        }
        throw new ProofException(ProofException.Kind.MALFORMED,
                "boolean flag must be 0 or 1, got " + b);
    }

    private static byte[] readFixedBytes(ByteBuffer buf, int expected) throws ProofException {
        int len = buf.get() & 0xFF;
        if (len != expected) {
            throw new ProofException(ProofException.Kind.MALFORMED,
                    "fixed field wrong size: expected " + expected + " got " + len);
        }
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return bytes;
    }

    private static byte[] readVariableBytes(ByteBuffer buf, int max) throws ProofException {
        int len = buf.getShort() & 0xFFFF;
        if (len > max) {
            throw new ProofException(ProofException.Kind.MALFORMED, "variable field too long");
        }
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return bytes;
    }
}
