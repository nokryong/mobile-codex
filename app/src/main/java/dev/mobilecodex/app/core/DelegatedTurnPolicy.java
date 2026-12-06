package dev.mobilecodex.app.core;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;

/**
 * Explicit owner-approved per-turn policy for issue #123.
 *
 * <p>Ordinary chats never construct this object: {@code null} means "existing
 * behavior" (full {@link ToolCatalog#all()} plus the configured approval
 * mapping). A delegated turn carries an explicit instance whose
 * {@code fullPhoneControl} flag was signed by the enrolled host key.
 * {@code true} requests the existing phone tools with the app-server Allow All
 * policy ({@code approvalPolicy=never}) for that turn only. {@code false}
 * withholds every {@link PhoneToolCatalog} tool and keeps the normal
 * approval mapping.
 *
 * <p>Phone callbacks are authorized only for the exact owning local thread
 * and app-server turn. Anything else — wrong thread, wrong turn, blank ids,
 * or a delegated session with no live policy (process restart) — is rejected
 * before {@code PhoneUseService} runs.
 */
public final class DelegatedTurnPolicy {
    private final boolean fullPhoneControl;
    private final String owningLocalThread;
    private final String owningTurnId;

    private DelegatedTurnPolicy(boolean fullPhoneControl, String owningLocalThread, String owningTurnId) {
        this.fullPhoneControl = fullPhoneControl;
        this.owningLocalThread = owningLocalThread;
        this.owningTurnId = owningTurnId;
    }

    /** Owner-approved flag with the exact owning thread/turn the host signed. */
    public static DelegatedTurnPolicy ownerApproved(boolean fullPhoneControl, String localThread, String turnId) {
        if (localThread == null || localThread.isBlank()) throw new IllegalArgumentException("owning thread is required");
        if (turnId == null) throw new IllegalArgumentException("owning turn is required");
        return new DelegatedTurnPolicy(fullPhoneControl, localThread, turnId);
    }

    public boolean fullPhoneControl() { return fullPhoneControl; }
    public String owningLocalThread() { return owningLocalThread; }
    public String owningTurnId() { return owningTurnId; }

    /** Allow All ({@code never}) is scoped to {@code true} only; {@code false} keeps the configured mapping. */
    public String approvalPolicy(String configuredApprovalPolicy) {
        if (fullPhoneControl) return "never";
        return configuredApprovalPolicy;
    }

    /** {@code true} turns expose the full catalog; {@code false} turns withhold every phone tool. */
    public JSONArray dynamicTools() {
        if (fullPhoneControl) return ToolCatalog.all();
        return ToolCatalog.allWithoutPhoneTools();
    }

    /** File/infra tools are unaffected by this policy; only phone tools are gated. */
    public boolean allowsPhoneTool(String tool) {
        if (!PhoneToolCatalog.NAMES.contains(tool)) return true;
        return fullPhoneControl;
    }

    /** Exact owning thread/turn match; blank or mismatched ids are rejected. */
    public void checkCallback(String callbackLocalThread, String callbackTurnId) throws IOException {
        if (owningLocalThread.isBlank() || owningTurnId.isBlank()
                || callbackLocalThread == null || callbackTurnId == null
                || !owningLocalThread.equals(callbackLocalThread) || !owningTurnId.equals(callbackTurnId)) {
            throw new IOException("Unexpected phone callback for this turn");
        }
        if (!fullPhoneControl) throw new IOException("Phone control is not authorized for this turn");
    }

    /**
     * Gate one phone-tool callback against the live delegated policy.
     *
     * @param activePolicy        the live delegated policy, or {@code null} when no delegated turn owns the engine.
     * @param sessionIsDelegated  whether the callback's session carries a delegation marker.
     * @param callbackLocalThread the callback's owning local thread.
     * @param callbackTurnId      the callback's owning app-server turn.
     * @param tool                the requested tool name.
     */
    public static void checkPhoneToolForTurn(DelegatedTurnPolicy activePolicy, boolean sessionIsDelegated,
            String callbackLocalThread, String callbackTurnId, String tool) throws IOException {
        if (!PhoneToolCatalog.NAMES.contains(tool)) return;
        if (activePolicy != null) {
            activePolicy.checkCallback(callbackLocalThread, callbackTurnId);
            return;
        }
        // No live delegated turn: ordinary chats keep current behavior, but a
        // delegated session that survived a restart must never run phone tools.
        if (sessionIsDelegated) throw new IOException("Delegated turn is not active after restart");
    }

    /**
     * Verify the app-server's effective settings for a delegated turn when the
     * response carries them. Absent fields mean "unavailable" and pass; present
     * fields must equal the requested values exactly.
     */
    public static void verifyServerResponse(JSONObject response, String expectedApprovalPolicy, String expectedSandbox)
            throws IOException {
        if (response == null) return;
        String effectiveApproval = response.optString("approvalPolicy", "");
        if (!effectiveApproval.isBlank() && !effectiveApproval.equals(expectedApprovalPolicy)) {
            throw new IOException("App-server approvalPolicy mismatch");
        }
        String effectiveSandbox = response.optString("sandbox", "");
        if (!effectiveSandbox.isBlank() && !effectiveSandbox.equals(expectedSandbox)) {
            throw new IOException("App-server sandbox mismatch");
        }
    }
}
