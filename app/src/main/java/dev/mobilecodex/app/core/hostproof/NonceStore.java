package dev.mobilecodex.app.core.hostproof;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One-time nonce ledger. A nonce can be consumed exactly once; concurrent
 * attempts race through {@link ConcurrentHashMap#putIfAbsent} so only one wins.
 */
public final class NonceStore {

    private final ConcurrentHashMap<BytesKey, Boolean> consumed = new ConcurrentHashMap<>();

    /**
     * @return true if this nonce was not already present and is now consumed
     */
    public boolean tryConsume(byte[] nonce) {
        return consumed.putIfAbsent(new BytesKey(nonce), Boolean.TRUE) == null;
    }

    public int size() {
        return consumed.size();
    }

    public void clear() {
        consumed.clear();
    }

    private record BytesKey(byte[] bytes) {
        @Override
        public boolean equals(Object o) {
            return o instanceof BytesKey other && Arrays.equals(bytes, other.bytes);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(bytes);
        }
    }
}
