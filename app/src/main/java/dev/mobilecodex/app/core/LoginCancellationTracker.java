package dev.mobilecodex.app.core;

import java.util.LinkedHashSet;
import java.util.Set;

/** Tracks only confirmed, explicit cancellations on the current engine transport.
 * Protocol IDs remain in memory and never enter diagnostic reports. */
public final class LoginCancellationTracker {
    private final Set<String> acknowledged = new LinkedHashSet<>();

    public void acknowledge(String loginId, String status) {
        if (loginId == null || loginId.isBlank() || !"canceled".equals(status)) return;
        acknowledged.add(loginId);
        // Lost notifications must not grow state indefinitely.
        if (acknowledged.size() > 32) acknowledged.remove(acknowledged.iterator().next());
    }

    public boolean consume(String loginId, boolean success, String error) {
        // Even if a completion races cancellation and succeeds, it must be handled.
        return acknowledged.remove(loginId) && !success && "cancelled".equals(LoginResultCategory.classify(error));
    }

    public void clear() { acknowledged.clear(); }
}
