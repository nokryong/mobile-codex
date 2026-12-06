package dev.mobilecodex.app.core;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;

/**
 * Per-turn policy for a signed paired-host task (issue #123).
 *
 * <p>Ordinary chats never construct this object: {@code null} means "existing
 * behavior" (full {@link ToolCatalog#all()} plus the configured approval
 * mapping). A paired-host turn always withholds every {@link PhoneToolCatalog}
 * tool and keeps the phone's configured approval mapping. A paired host cannot
 * enable Phone Control or change approvals; unattended phone control is out of
 * scope.
 *
 * <p>Phone callbacks are rejected for the owning turn, for any other turn, and
 * for a delegated session with no live policy (process restart) before
 * {@code PhoneUseService} runs.
 */
public final class DelegatedTurnPolicy {
    private final String owningLocalThread;
    private final String owningTurnId;

    private DelegatedTurnPolicy(String owningLocalThread, String owningTurnId) {
        this.owningLocalThread = owningLocalThread;
        this.owningTurnId = owningTurnId;
    }

    /** Policy for the exact owning thread/turn of a signed paired-host task. */
    public static DelegatedTurnPolicy pairedHost(String localThread, String turnId) {
        if (localThread == null || localThread.isBlank()) throw new IllegalArgumentException("owning thread is required");
        if (turnId == null) throw new IllegalArgumentException("owning turn is required");
        return new DelegatedTurnPolicy(localThread, turnId);
    }

    public String owningLocalThread() { return owningLocalThread; }
    public String owningTurnId() { return owningTurnId; }

    /** The phone's configured approval mapping, unchanged. */
    public String approvalPolicy(String configuredApprovalPolicy) {
        return configuredApprovalPolicy;
    }

    /** File tools only; every phone tool is withheld. */
    public JSONArray dynamicTools() {
        return ToolCatalog.allWithoutPhoneTools();
    }

    /** File/infra tools are unaffected by this policy; phone tools are never allowed. */
    public boolean allowsPhoneTool(String tool) {
        return !PhoneToolCatalog.NAMES.contains(tool);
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
        if (activePolicy != null) throw new IOException("Phone control is not available to paired-host tasks");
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
