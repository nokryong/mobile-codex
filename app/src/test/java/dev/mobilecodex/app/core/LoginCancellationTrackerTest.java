package dev.mobilecodex.app.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class LoginCancellationTrackerTest {
    private static final String CANCELLED = "Login was not completed";

    @Test public void suppressesOnlyMatchingAcknowledgedCancellationOnce() {
        var tracker = new LoginCancellationTracker();
        tracker.acknowledge("attempt", "canceled");
        assertFalse(tracker.consume("different", false, CANCELLED));
        assertTrue(tracker.consume("attempt", false, CANCELLED));
        assertFalse(tracker.consume("attempt", false, CANCELLED));
    }

    @Test public void unacknowledgedAndMalformedCancellationRemainReportable() {
        var tracker = new LoginCancellationTracker();
        tracker.acknowledge("attempt", "notFound");
        tracker.acknowledge("", "canceled");
        tracker.acknowledge(null, "canceled");
        assertFalse(tracker.consume("attempt", false, CANCELLED));
        assertFalse(tracker.consume("", false, CANCELLED));
        assertFalse(tracker.consume(null, false, CANCELLED));
    }

    @Test public void successAndActualFailureAreNeverSuppressed() {
        var tracker = new LoginCancellationTracker();
        tracker.acknowledge("success", "canceled");
        assertFalse(tracker.consume("success", true, CANCELLED));
        tracker.acknowledge("failure", "canceled");
        assertFalse(tracker.consume("failure", false, "device auth failed with status 503 Service Unavailable"));
        assertFalse(tracker.consume("failure", false, CANCELLED));
        tracker.acknowledge("unknown", "canceled");
        assertFalse(tracker.consume("unknown", false, null));
    }

    @Test public void transportChangeClearsOldAttemptsAndBoundedHistoryKeepsNewest() {
        var tracker = new LoginCancellationTracker();
        tracker.acknowledge("old-transport", "canceled");
        tracker.clear();
        assertFalse(tracker.consume("old-transport", false, CANCELLED));
        for (int i = 0; i < 33; i++) tracker.acknowledge("attempt-" + i, "canceled");
        assertFalse(tracker.consume("attempt-0", false, CANCELLED));
        assertTrue(tracker.consume("attempt-1", false, CANCELLED));
        assertTrue(tracker.consume("attempt-32", false, CANCELLED));
    }
}
