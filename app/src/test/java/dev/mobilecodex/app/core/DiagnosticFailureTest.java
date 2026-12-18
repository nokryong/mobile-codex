package dev.mobilecodex.app.core;

import java.io.IOException;
import java.util.concurrent.CompletionException;
import org.json.JSONObject;
import org.junit.Test;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

public class DiagnosticFailureTest {
    @Test public void expectedInputDoesNotCreateAnActionReport() throws Exception {
        Object operation = new Object();
        IOException rejection = new DiagnosticFailure.InputRejected("private input");
        assertNull(DiagnosticFailure.actionSnapshot(rejection, operation));
        assertNull(DiagnosticFailure.actionSnapshot(new CompletionException(rejection), operation));
        assertEquals("io_failure", DiagnosticFailure.actionSnapshot(new IOException("private input"), operation).getString("errorCode"));
        var measured = new DiagnosticFailure("private input", rejection, operation, obj("errorCode", "start_failure", "stage", "before_spawn"));
        assertEquals("start_failure", DiagnosticFailure.actionSnapshot(measured, operation).getString("errorCode"));
    }
    @Test public void classifiesErrorsWithoutSerializingTheirMessagesOrRemoteData() throws Exception {
        Object operation = new Object();
        assertEquals("request_timeout", DiagnosticFailure.snapshot(new CompletionException(new java.util.concurrent.TimeoutException("secret")), operation).getString("errorCode"));
        assertEquals("permission_denied", DiagnosticFailure.snapshot(new SecurityException("secret"), operation).getString("errorCode"));
        assertEquals("io_failure", DiagnosticFailure.snapshot(new IOException("secret"), operation).getString("errorCode"));
        for (Object info : new Object[]{"usageLimitExceeded", obj("usageLimitExceeded", obj("token", "secret"))}) {
            JSONObject error = obj("message", "secret /path", "codexErrorInfo", info);
            JSONObject result = DiagnosticFailure.snapshot(new DiagnosticFailure.RpcFailure("secret", error), operation);
            assertEquals("usage_limit", result.getString("errorCode")); assertFalse(result.toString().contains("secret"));
        }
        assertEquals("rpc_internal", DiagnosticFailure.remoteCategory(obj("code", -32603, "data", "secret")));
        assertEquals("rpc_rejected", DiagnosticFailure.remoteCategory(obj("code", 4294934693L)));
        assertEquals("turn_failed", DiagnosticFailure.remoteCategory(obj("codexErrorInfo", "secret")));
    }
    @Test public void onlyTheSameFailedOperationCanUseItsStartupMeasurements() throws Exception {
        Object login = new Object();
        JSONObject measured = obj("errorCode", "initialize_timeout", "stage", "initialize_sent", "stdoutBytes", 12);
        Throwable failure = new DiagnosticFailure("private error /path token", new IOException("private cause"), login, measured);
        measured.put("stdoutBytes", 999);
        assertEquals(12, DiagnosticFailure.snapshot(new CompletionException(failure), login).getLong("stdoutBytes"));
        JSONObject laterChat = DiagnosticFailure.snapshot(failure, new Object());
        assertEquals("operation_failed", laterChat.getString("errorCode")); assertFalse(laterChat.has("stdoutBytes"));
        assertFalse(laterChat.toString().contains("private"));
        assertFalse(DiagnosticFailure.snapshot(new IOException("later failure"), login).has("stdoutBytes"));
    }
    @Test public void ambiguousFileErrorsAndOtherOperationsNeverSupplyALoginFailureKind() throws Exception {
        Object operation = new Object();
        Throwable wrapped = new IOException("private", new java.nio.file.AccessDeniedException("/private/path"));
        for (Throwable error : new Throwable[]{new java.io.FileNotFoundException("Permission denied: /private"),
                new IOException("ENOENT /private"), new DiagnosticFailure("private", wrapped, new Object(), obj())}) {
            var failure = DiagnosticFailure.login(error, operation, "login_account_apply", "active", null);
            assertEquals("unknown", DiagnosticFailure.snapshot(failure, operation).getString("failureKind"));
        }
        var failure = DiagnosticFailure.login(wrapped, operation, "login_account_apply", "active", null);
        assertEquals("permission_denied", DiagnosticFailure.snapshot(failure, operation).getString("failureKind"));
    }
    @Test public void replacementProcessAndRollbackCannotOverwriteTheOriginalFailure() throws Exception {
        Object operation = new Object();
        StartupDiagnostics first = new StartupDiagnostics(); first.bytes(12);
        Throwable original = new DiagnosticFailure("first execution", null, operation, first.snapshot("start_failure", "pending", false, 1, "none"));
        StartupDiagnostics replacement = new StartupDiagnostics(); replacement.bytes(300);
        Throwable rollback = new DiagnosticFailure("replacement execution", null, operation, replacement.snapshot("start_failure", "active", false, 2, "none"));
        original.addSuppressed(rollback);
        JSONObject snapshot = DiagnosticFailure.snapshot(original, operation);
        assertEquals(12, snapshot.getLong("stdoutBytes")); assertEquals("pending", snapshot.getString("homeKind"));
        assertEquals(300, DiagnosticFailure.snapshot(rollback, operation).getLong("stdoutBytes"));
        snapshot.put("stdoutBytes", 900);
        assertEquals(12, DiagnosticFailure.snapshot(original, operation).getLong("stdoutBytes"));
        assertFalse(DiagnosticFailure.snapshot(null, new Object()).has("stdoutBytes"));
    }
}
