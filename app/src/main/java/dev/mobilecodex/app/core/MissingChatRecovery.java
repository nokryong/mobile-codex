package dev.mobilecodex.app.core;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Narrow recovery for the pinned app-server's explicit, pre-turn missing-thread replies. */
public final class MissingChatRecovery {
    private MissingChatRecovery() {}
    public static boolean missingRollout(Throwable failure, String threadId) {
        return exact(failure, threadId, "no rollout found for thread id ");
    }
    public static boolean unloadedThread(Throwable failure, String threadId) {
        return exact(failure, threadId, "thread not found: ");
    }
    private static boolean exact(Throwable failure, String threadId, String prefix) {
        if (threadId == null || threadId.isBlank()) return false;
        while ((failure instanceof ExecutionException || failure instanceof CompletionException) && failure.getCause() != null)
            failure = failure.getCause();
        return failure instanceof DiagnosticFailure.RpcFailure rpc && rpc.hasCode(-32600)
            && (prefix + threadId).equals(rpc.getMessage());
    }
    /** Do not transfer any saved history or queued work to a different native thread. */
    public static boolean emptyDisposableThread(JSONObject session) {
        if (session == null) return false;
        JSONArray messages = session.optJSONArray("messages"), queued = session.optJSONArray("queuedMessages");
        return messages != null && messages.length() == 0
            && (!session.has("queuedMessages") || (queued != null && queued.length() == 0))
            && !session.optBoolean("deletionPending") && !session.optBoolean("approvalPending")
            && !session.optBoolean("forkContextPending") && session.optString("turnDiff").isBlank()
            && session.optJSONObject("proOperation") == null;
    }
}
