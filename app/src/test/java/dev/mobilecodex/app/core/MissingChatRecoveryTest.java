package dev.mobilecodex.app.core;

import org.junit.Test;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CompletionException;
import java.io.IOException;

public class MissingChatRecoveryTest {
    private static final String ID = "remote-saved";
    private static DiagnosticFailure.RpcFailure rpc(String message, int code) {
        return new DiagnosticFailure.RpcFailure(message, obj("code", code));
    }
    @Test public void matchOnlyTheExactPinnedProtocolRepliesForThisThread() {
        assertTrue(MissingChatRecovery.missingRollout(new ExecutionException(rpc("no rollout found for thread id " + ID, -32600)), ID));
        assertTrue(MissingChatRecovery.unloadedThread(new CompletionException(rpc("thread not found: " + ID, -32600)), ID));
        assertFalse(MissingChatRecovery.missingRollout(rpc("no rollout found for thread id other", -32600), ID));
        assertFalse(MissingChatRecovery.unloadedThread(rpc("thread not found: " + ID, -32602), ID));
        assertFalse(MissingChatRecovery.unloadedThread(rpc("thread not found: " + ID + " extra", -32600), ID));
        assertFalse(MissingChatRecovery.missingRollout(new IOException("no rollout found for thread id " + ID), ID));
        assertFalse(MissingChatRecovery.unloadedThread(rpc("Invalid request: invalid input", -32600), ID));
        assertFalse(MissingChatRecovery.unloadedThread(rpc("thread not found: ", -32600), ""));
    }
    @Test public void neverReplaceAChatWithHistoryOrPendingWork() {
        assertTrue(MissingChatRecovery.emptyDisposableThread(obj("messages", array())));
        assertFalse(MissingChatRecovery.emptyDisposableThread(obj()));
        assertFalse(MissingChatRecovery.emptyDisposableThread(obj("messages", array(obj("text", "keep")))));
        assertFalse(MissingChatRecovery.emptyDisposableThread(obj("messages", array(), "queuedMessages", array(obj("text", "pending")))));
        assertFalse(MissingChatRecovery.emptyDisposableThread(obj("messages", array(), "queuedMessages", "malformed")));
        for (String flag : new String[]{"deletionPending", "approvalPending", "forkContextPending"})
            assertFalse(MissingChatRecovery.emptyDisposableThread(obj("messages", array(), flag, true)));
        assertFalse(MissingChatRecovery.emptyDisposableThread(obj("messages", array(), "turnDiff", "keep")));
        assertFalse(MissingChatRecovery.emptyDisposableThread(obj("messages", array(), "proOperation", obj("id", "pending"))));
    }
}
