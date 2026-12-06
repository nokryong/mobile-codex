package dev.mobilecodex.app.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class PhoneControlGateTest {
    @Test public void processStartsDisarmed() {
        PhoneControlGate gate = new PhoneControlGate();
        assertFalse(gate.enabled()); assertThrows(IllegalStateException.class, gate::ticket);
    }
    @Test public void stopThenReenableDoesNotAuthorizeAnOldQueuedAction() {
        PhoneControlGate gate = new PhoneControlGate(); gate.enable(); long queued = gate.ticket();
        gate.check(queued); gate.stop();
        assertThrows(IllegalStateException.class, () -> gate.check(queued));
        gate.enable(); assertThrows(IllegalStateException.class, () -> gate.check(queued));
        gate.check(gate.ticket());
    }
    @Test public void stopWinsOverQueuedActivation() {
        PhoneControlGate gate = new PhoneControlGate();
        long beforePosting = gate.generation();
        gate.stop();
        assertThrows(IllegalStateException.class, () -> gate.enableIfCurrent(beforePosting));
        assertFalse(gate.enabled());
    }

    @Test public void oldTaskCleanupCannotStopNewConsent() {
        PhoneControlGate gate = new PhoneControlGate();
        long first = gate.enableIfCurrent(gate.generation());
        gate.enable();
        assertFalse(gate.stopIfCurrent(first));
        assertTrue(gate.stopIfCurrent(gate.ticket()));
        assertFalse(gate.enabled());
    }
}
