package dev.mobilecodex.app;

import android.app.Application;
import dev.mobilecodex.app.core.*;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.*;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class)
public class EngineDiagnosticTest {
    private Engine engine;
    private final List<JSONObject> diagnostics = new CopyOnWriteArrayList<>();
    private final List<JSONObject> recoveries = new CopyOnWriteArrayList<>();
    private final List<String> loginEvents = new CopyOnWriteArrayList<>();
    @Before public void before() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        remove(new File(context.getFilesDir(), ".codex"));
        remove(new File(context.getFilesDir(), "account-profiles"));
        Files.deleteIfExists(new File(context.getFilesDir(), "sessions.json").toPath());
        engine = new Engine(context);
        engine.attach(new Engine.Ui() {
            @Override public void event(String name, JSONObject data) {
                if (name.equals("diagnostics.available")) diagnostics.add(data);
                if (name.equals("diagnostics.cleared")) recoveries.add(data);
                if (name.equals("error") || name.equals("login.completed")) loginEvents.add(name);
            }
            @Override public void approval(Engine.Approval approval) { fail("unexpected approval"); }
        });
        handle("state");
    }
    @After public void after() throws Exception {
        engine.io.shutdownNow();
        ((ScheduledExecutorService) field("approvalTimer")).shutdownNow();
    }
    private static void remove(File file) {
        File[] children = file.listFiles(); if (children != null) for (File child : children) remove(child);
        file.delete();
    }
    private Object field(String name) throws Exception {
        var field = Engine.class.getDeclaredField(name); field.setAccessible(true); return field.get(engine);
    }
    private void field(String name, Object value) throws Exception {
        var field = Engine.class.getDeclaredField(name); field.setAccessible(true); field.set(engine, value);
    }
    private JSONObject handle(String action) throws Exception {
        return handle(action, obj());
    }
    private JSONObject handle(String action, JSONObject args) throws Exception {
        var result = new CompletableFuture<JSONObject>();
        engine.handle(action, args, (value, error) -> { if (error == null) result.complete(value); else result.completeExceptionally(error); });
        return result.get(5, TimeUnit.SECONDS);
    }
    private void notification(String name, JSONObject value) throws Exception {
        engine.io.submit(() -> {
            try {
                Method method = Engine.class.getDeclaredMethod("onNotification", String.class, JSONObject.class);
                method.setAccessible(true); method.invoke(engine, name, value);
            } catch (Exception error) { throw new RuntimeException(error); }
        }).get(5, TimeUnit.SECONDS);
    }
    private JSONObject loginPreview(int index, String stage, String kind) throws Exception {
        var reports = new ErrorReports(RuntimeEnvironment.getApplication());
        reports.capture(diagnostics.get(index));
        JSONObject payload = reports.preview().getJSONObject("payload");
        assertEquals(3, payload.getInt("schema"));
        assertEquals(stage, payload.getString("stage"));
        assertEquals(kind, payload.getString("failureKind"));
        assertFalse(payload.toString().contains("private"));
        return payload;
    }
    @Test public void failedLoginNotificationAndChatErrorRecordTheirActualOperations() throws Exception {
        engine.setTestTransport((method, params) -> obj());
        handle("auth.login");
        notification("account/login/completed", obj("success", false, "error", "private login token /path"));
        assertEquals("login", diagnostics.get(0).getString("operation"));
        assertEquals("login_failed", diagnostics.get(0).getString("errorCode"));
        assertTrue(loginPreview(0, "login_result", "unknown").isNull("elapsedMs"));
        notification("error", obj("error", obj("message", "private conversation")));
        assertEquals("chat", diagnostics.get(1).getString("operation"));
        notification("error", obj("error", obj("message", "private conversation", "codexErrorInfo", "usageLimitExceeded")));
        assertEquals("usage_limit", diagnostics.get(2).getString("errorCode"));
        assertFalse(diagnostics.toString().contains("private"));
    }
    @Test public void startupFailureDoesNotSupplyMeasurementsToTheNextActionOrNotification() throws Exception {
        // Inject a frozen launch failure at the existing in-process transport seam.
        engine.setTestTransport((method, params) -> {
            StartupDiagnostics stats = new StartupDiagnostics(); stats.bytes(17);
            throw new DiagnosticFailure("test launch failure", null, field("diagnosticOperation"), stats.snapshot("start_failure", "pending", false, 1, "none"));
        });
        assertThrows(ExecutionException.class, () -> handle("auth.login"));
        assertEquals("login", diagnostics.get(0).getString("operation"));
        assertEquals(17, diagnostics.get(0).getLong("stdoutBytes"));
        assertThrows(ExecutionException.class, () -> handle("chat.invalid"));
        assertEquals("chat", diagnostics.get(1).getString("operation"));
        assertFalse(diagnostics.get(1).has("stdoutBytes"));
        notification("account/login/completed", obj("success", false));
        assertEquals("login", diagnostics.get(2).getString("operation"));
        assertFalse(diagnostics.get(2).has("stdoutBytes"));
    }
    @Test public void staleWorkspaceAndOversizedInstructionsDoNotReplaceAnActionableReport() throws Exception {
        assertThrows(ExecutionException.class, () -> handle("runtime.start"));
        assertEquals(1, diagnostics.size());
        JSONObject original = diagnostics.get(0);
        assertEquals("start", original.getString("operation"));
        var stale = assertThrows(ExecutionException.class, () -> handle("files.list", obj("workspaceKey", "outdated")));
        assertTrue(stale.getCause() instanceof DiagnosticFailure.InputRejected);
        var oversized = assertThrows(ExecutionException.class, () -> handle("instructions.save", obj("content", "a".repeat(65537))));
        assertTrue(oversized.getCause() instanceof DiagnosticFailure.InputRejected);
        assertEquals(1, diagnostics.size());
        assertSame(original, diagnostics.get(0));
        assertThrows(ExecutionException.class, () -> handle("unknown.operation"));
        assertEquals("io_failure", diagnostics.get(1).getString("errorCode"));
    }
    @Test public void refusedChatInputDoesNotOverwriteARealChatStorageFailure() throws Exception {
        var files = RuntimeEnvironment.getApplication().getFilesDir();
        String id = java.util.UUID.randomUUID().toString();
        File attachment = new File(new File(files, "attachments"), id);
        assertTrue(attachment.mkdirs());
        try {
            // Previously imported attachment: metadata survives but the stored original is gone.
            Utf8Files.write(new File(attachment, "metadata.json").toPath(), obj("filename", "missing.txt").toString());
            var ioFailure = assertThrows(ExecutionException.class,
                () -> handle("chat.send", obj("attachments", array(id))));
            assertTrue(ioFailure.getCause() instanceof DiagnosticFailure.StorageFailure);
            assertTrue(ioFailure.getCause().getCause() instanceof FileNotFoundException);
            assertEquals(1, diagnostics.size());
            JSONObject original = diagnostics.get(0);
            assertEquals("chat", original.getString("operation"));
            assertEquals("storage_failure", original.getString("errorCode"));
            assertEquals("chat_turn", original.getString("stage"));
            assertEquals(4, DiagnosticReport.build(original, "0.6.9",35,"arm64","other","phone","unknown","unknown").getInt("schema"));

            String missing = new File(attachment, "stale-mention.txt").getAbsolutePath();
            assertChatInputRefused(obj("attachments", array("invalid-id")), "잘못된 첨부 파일 ID입니다.");
            assertChatInputRefused(obj("text", "   "), "메시지나 첨부 파일을 추가해 주세요.");
            assertChatInputRefused(obj("text", "x".repeat(50001)), "메시지는 최대 50,000자까지 입력할 수 있습니다.");
            assertChatInputRefused(obj("mentions", array(obj("name", "selected file", "path", missing))), "멘션 파일을 읽을 수 없습니다.");
            assertEquals(1, diagnostics.size());
            assertSame(original, diagnostics.get(0));
        } finally { remove(attachment); }
    }
    @Test public void staleHistoryRequestsDoNotReplaceAnActionableReport() throws Exception {
        assertThrows(ExecutionException.class, () -> handle("runtime.start"));
        assertEquals(1, diagnostics.size());
        JSONObject original = diagnostics.get(0);
        JSONObject session = obj("id", "local-history", "messages", array(obj("id", "m1", "role", "assistant", "text", "one"),
            obj("id", "m2", "role", "assistant", "text", "two")));
        ((org.json.JSONArray) field("sessions")).put(session);
        field("active", session); field("threadId", "local-history");

        var malformed = assertThrows(ExecutionException.class, () -> handle("chat.history", obj()));
        assertTrue(malformed.getCause() instanceof DiagnosticFailure.InputRejected);
        var stale = assertThrows(ExecutionException.class,
            () -> handle("chat.history", obj("threadId", "local-history", "beforeId", "missing")));
        assertTrue(stale.getCause() instanceof DiagnosticFailure.InputRejected);
        var locate = assertThrows(ExecutionException.class,
            () -> handle("chat.locate", obj("threadId", "outdated", "messageId", "m1")));
        assertTrue(locate.getCause() instanceof DiagnosticFailure.InputRejected);
        var missingChat = assertThrows(ExecutionException.class,
            () -> handle("chat.bookmark", obj("id", "missing", "enabled", true, "messageId", "m1")));
        assertTrue(missingChat.getCause() instanceof DiagnosticFailure.InputRejected);
        var valid = handle("chat.history", obj("threadId", "local-history", "beforeId", "m2"));
        assertEquals("m1", valid.getJSONArray("messages").getJSONObject(0).getString("id"));
        assertEquals(1, diagnostics.size());
        assertSame(original, diagnostics.get(0));
    }
    @Test public void rejectedQueueSteerAndRenameDoNotReplaceMeasuredStorageFailure() throws Exception {
        assertThrows(ExecutionException.class, () -> handle("runtime.start"));
        var original = diagnostics.get(0);
        for (String action : List.of("chat.queue.pause", "chat.queue.run", "chat.queue.add", "chat.queue.remove", "chat.queue.edit", "chat.queue.move")) {
            var failure = assertThrows(ExecutionException.class, () -> handle(action, obj()));
            assertTrue(action, failure.getCause() instanceof DiagnosticFailure.InputRejected);
        }
        for (JSONObject args : List.of(obj("text", ""), obj("text", "follow-up", "expectedTurnId", "completed"))) {
            var failure = assertThrows(ExecutionException.class, () -> handle("chat.steer", args));
            assertTrue(failure.getCause() instanceof DiagnosticFailure.InputRejected);
        }
        var rename = assertThrows(ExecutionException.class, () -> handle("chat.rename", obj("id", "private-id", "title", " ")));
        assertTrue(rename.getCause() instanceof DiagnosticFailure.InputRejected);
        assertEquals(1, diagnostics.size());
        assertSame(original, diagnostics.get(0));
    }
    @Test public void rpcInternalAtLoginIsStillARealLoginFailureWithNoPrivateContent() throws Exception {
        engine.setTestTransport((method, params) -> {
            if (method.equals("account/login/start"))
                throw new DiagnosticFailure.RpcFailure("private-token /private/path", obj("code", -32603, "message", "private-token"));
            return obj();
        });
        assertThrows(ExecutionException.class, () -> handle("auth.login"));
        var report = loginPreview(0, "login_rpc", "unknown");
        assertEquals("rpc_internal", report.getString("errorCode"));
        assertEquals("login", report.getString("operation"));
    }
    @Test public void otherActionRpcInternalRetainsMeasuredStartupStageAndNoPrivateContent() throws Exception {
        for (String stage : List.of("account_read", "limits_read", "conversation_restore")) {
            engine.setTestTransport((method, params) -> {
                StartupDiagnostics stats = new StartupDiagnostics(); stats.initialized(); stats.stage(stage);
                throw new DiagnosticFailure("private-token", null, field("diagnosticOperation"),
                    stats.snapshot("rpc_internal", "active", true, -1, "none"));
            });
            assertThrows(ExecutionException.class, () -> handle("models.refresh"));
            JSONObject report = DiagnosticReport.build(diagnostics.get(diagnostics.size()-1),"0.6.9",35,"arm64","other","phone","unknown","unknown");
            assertEquals(4, report.getInt("schema"));
            assertEquals("rpc_internal", report.getString("errorCode"));
            assertEquals("other", report.getString("operation"));
            assertEquals(stage, report.getString("stage"));
            assertFalse(report.toString().contains("private"));
        }
    }
    private void assertChatInputRefused(JSONObject args, String message) {
        var failure = assertThrows(ExecutionException.class, () -> handle("chat.send", args));
        assertTrue(failure.getCause() instanceof DiagnosticFailure.InputRejected);
        assertEquals(Texts.t(message), failure.getCause().getMessage());
    }
    @Test public void oldProcessDisconnectCannotReportOrBorrowReplacementMeasurements() throws Exception {
        Child old = new Child(), replacement = new Child();
        field("process", replacement); field("ready", true);
        engine.io.submit(() -> engine.codexDisconnected(old, null, null, new RuntimeFailure.Tail())).get(5, TimeUnit.SECONDS);
        assertTrue(diagnostics.isEmpty()); assertTrue(replacement.isAlive());
        engine.io.submit(() -> engine.codexDisconnected(replacement, null, null, new RuntimeFailure.Tail())).get(5, TimeUnit.SECONDS);
        assertEquals(1, diagnostics.size());
        JSONObject report = DiagnosticReport.build(diagnostics.get(0), "0.3.6", 35, "arm64", "other", "phone", "unknown", "unknown");
        assertEquals("transport_closed", report.getString("errorCode")); assertEquals("running", report.getString("stage"));
        assertEquals("start", report.getString("operation"));
        assertTrue(report.isNull("stdoutBytes")); assertTrue(report.isNull("elapsedMs"));
        assertEquals(-1, report.getLong("spawnMs")); assertTrue(report.getBoolean("processAlive"));
    }
    @Test public void disconnectDuringLoginIsNotAStartupOrChatFailure() throws Exception {
        Child child = new Child();
        field("process", child); field("ready", true); field("loginInProgress", true);
        engine.io.submit(() -> engine.codexDisconnected(child, null, null, new RuntimeFailure.Tail())).get(5, TimeUnit.SECONDS);
        assertEquals("login", diagnostics.get(0).getString("operation"));
        assertFalse(diagnostics.get(0).has("spawnMs"));
    }
    @Test public void preparationFailureReportsStageBeforeProcessCreation() throws Exception {
        assertThrows(ExecutionException.class, () -> handle("runtime.start"));
        JSONObject diagnostic = diagnostics.get(0);
        assertEquals("runtime_check", diagnostic.getString("stage"));
        assertEquals("start", diagnostic.getString("operation"));
        assertEquals(-1, diagnostic.getLong("spawnMs"));
        assertFalse(diagnostic.getBoolean("processAlive"));
    }
    @Test public void unansweredModelsRefreshRecordsItsOwnRequestDeadline() throws Exception {
        var sent = new ByteArrayOutputStream();
        try (var rpc = new RpcClient(InputStream.nullInputStream(), sent, new RpcClient.Listener() {
            public void notification(String method, JSONObject params) {}
            public void request(Object id, String method, JSONObject params) {}
            public void disconnected(Throwable error) {}
        })) {
            field("process", new Child()); field("rpc", rpc); field("ready", true);
            var result = new CompletableFuture<JSONObject>();
            engine.handle("models.refresh", obj(), (value, error) -> {
                if (error == null) result.complete(value); else result.completeExceptionally(error);
            });
            var failure = assertThrows(ExecutionException.class, () -> result.get(25, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof TimeoutException);
            assertEquals("model/list", parse(sent.toString("UTF-8").trim()).getString("method"));
            assertEquals(1, diagnostics.size());
            var report = DiagnosticReport.build(diagnostics.get(0), "0.6.3", 31, "arm64", "other", "tablet", "le4gb", "4k");
            assertEquals("request_timeout", report.getString("errorCode"));
            assertEquals("other", report.getString("operation"));
            assertTrue(report.getLong("elapsedMs") >= 10000);
            assertEquals(-1, report.getLong("firstByteMs"));
            assertFalse(report.toString().contains("model/list"));
        }
    }
    @Test public void loginRpcFailureRetainsStageAndSafeExceptionCategory() throws Exception {
        engine.setTestTransport((method, params) -> {
            if (method.equals("account/login/start")) throw new java.net.SocketTimeoutException("private-token /private/path");
            return obj();
        });
        assertThrows(ExecutionException.class, () -> handle("auth.login"));
        JSONObject diagnostic = diagnostics.get(0);
        assertEquals("login_rpc", diagnostic.getString("stage"));
        assertEquals("request_timeout", diagnostic.getString("errorCode"));
        assertEquals("active", diagnostic.getString("homeKind"));
        assertFalse(diagnostic.toString().contains("private"));
        assertFalse(diagnostic.has("stdoutBytes"));
        assertTrue(loginPreview(0, "login_rpc", "timeout").getLong("elapsedMs") >= 0);
    }
    @Test public void loginPreparationFailureDoesNotRollbackOrEraseLiveLogin() throws Exception {
        field("liveRemote", "private-remote"); field("loginInProgress", true);
        assertThrows(ExecutionException.class, () -> handle("auth.login"));
        assertEquals("login_prepare", diagnostics.get(0).getString("stage"));
        assertEquals("active", loginPreview(0, "login_prepare", "busy").getString("homeKind"));
        assertEquals(true, field("loginInProgress"));
        assertEquals("private-remote", field("liveRemote"));
        assertFalse(diagnostics.toString().contains("private"));
    }

    @Test public void missingLoginFileIsDistinguishedFromANonFileAtTheSameBoundary() throws Exception {
        File auth = new File(engine.processHomeForTest(), "auth.json");
        // An active profile with no recoverable snapshot is not a first login.
        Utf8Files.write(new File(RuntimeEnvironment.getApplication().getFilesDir(), "account-profiles/active").toPath(), "missing-snapshot\n");
        assertFalse(auth.exists());
        assertThrows(ExecutionException.class, () -> handle("auth.add"));
        loginPreview(0, "login_home_prepare", "file_missing");
        assertTrue(auth.mkdir());
        assertThrows(ExecutionException.class, () -> handle("auth.add"));
        loginPreview(1, "login_home_prepare", "unknown");
    }
    @Test public void mismatchedCompletionLeavesTheCurrentLoginUntouched() throws Exception {
        engine.setTestTransport((method, params) -> obj("loginId", "current-attempt"));
        handle("auth.login");
        Object pending = field("pendingLogin");
        assertNotNull(pending);
        loginEvents.clear();
        for (boolean success : new boolean[]{false, true}) {
            notification("account/login/completed", obj("success", success, "loginId", "previous-attempt"));
            assertEquals(true, field("loginInProgress"));
            assertSame(pending, field("pendingLogin"));
            assertTrue(diagnostics.isEmpty());
            assertTrue(loginEvents.isEmpty());
        }
    }
    @Test public void acknowledgedCancelDoesNotReportFailureOrInterruptRetry() throws Exception {
        engine.setTestTransport((method, params) -> method.equals("account/login/cancel")
            ? obj("status", "canceled") : obj("loginId", "first-attempt"));
        handle("auth.login");
        handle("auth.cancel", obj("loginId", "first-attempt"));
        loginEvents.clear();
        notification("account/login/completed", obj("success", false, "loginId", "first-attempt",
            "error", "Login was not completed"));
        assertTrue(diagnostics.isEmpty());
        assertTrue(loginEvents.isEmpty());
        assertEquals(false, field("loginInProgress"));

        engine.setTestTransport((method, params) -> method.equals("account/login/cancel")
            ? obj("status", "canceled") : obj("loginId", "second-attempt"));
        handle("auth.login");
        handle("auth.cancel", obj("loginId", "second-attempt"));
        engine.setTestTransport((method, params) -> obj("loginId", "third-attempt"));
        handle("auth.login");
        Object pending = field("pendingLogin");
        loginEvents.clear();
        notification("account/login/completed", obj("success", false, "loginId", "second-attempt",
            "error", "Login was not completed"));
        assertTrue(diagnostics.isEmpty());
        assertTrue(loginEvents.isEmpty());
        assertEquals(true, field("loginInProgress"));
        assertSame(pending, field("pendingLogin"));

        // Cancellation without a confirmed user request remains diagnosable.
        notification("account/login/completed", obj("success", false, "loginId", "third-attempt",
            "error", "Login was not completed"));
        loginPreview(0, "login_result", "cancelled");
    }

    @Test public void unacknowledgedCancelStillReportsCompletion() throws Exception {
        engine.setTestTransport((method, params) -> method.equals("account/login/cancel")
            ? obj("status", "notFound") : obj("loginId", "first-attempt"));
        handle("auth.login");
        handle("auth.cancel", obj("loginId", "first-attempt"));
        notification("account/login/completed", obj("success", false, "loginId", "first-attempt",
            "error", "Login was not completed"));
        assertTrue(loginPreview(0, "login_result", "cancelled").isNull("elapsedMs"));
    }

    @Test public void completionOnlyUsesTheMatchingAttemptClockAndNeverClassifiesItsText() throws Exception {
        engine.setTestTransport((method, params) -> obj("loginId", "private-attempt"));
        handle("auth.login");
        org.robolectric.shadows.ShadowSystemClock.advanceBy(350, TimeUnit.MILLISECONDS);
        JSONObject completion = obj("success", false, "loginId", "private-attempt",
            "error", "timeout permission denied private-token@example.test /private/path");
        notification("account/login/completed", completion);
        long elapsed = loginPreview(0, "login_result", "unknown").getLong("elapsedMs");
        assertTrue(elapsed >= 300);
        assertEquals(0, elapsed % 100);
        notification("account/login/completed", completion);
        assertTrue(loginPreview(1, "login_result", "unknown").isNull("elapsedMs"));
    }
    @Test public void loginCompletionDistinguishesPinnedRuntimeBoundariesWithoutRetainingText() throws Exception {
        String[][] cases = {
            {"Login was not completed", "cancelled"},
            {"device auth timed out after 15 minutes", "timeout"},
            {"device auth failed with status 400 Bad Request", "device_poll_http"},
            {"device auth failed with status 429 Too Many Requests", "device_poll_rate_limited"},
            {"device auth failed with status 503 Service Unavailable", "device_poll_server_error"},
            {"device code exchange failed: private-token@example.test /private/path", "token_exchange"},
            {"private-token@example.test timeout permission denied", "unknown"},
            {"device auth failed with status 429 private-token@example.test", "unknown"}
        };
        for (int i = 0; i < cases.length; i++) {
            String id = "private-attempt-" + i;
            engine.setTestTransport((method, params) -> obj("loginId", id));
            handle("auth.login");
            org.robolectric.shadows.ShadowSystemClock.advanceBy(100, TimeUnit.MILLISECONDS);
            notification("account/login/completed", obj("success", false, "loginId", id, "error", cases[i][0]));
            JSONObject report = loginPreview(i, "login_result", cases[i][1]);
            assertEquals("login_failed", report.getString("errorCode"));
            assertTrue(report.getLong("elapsedMs") >= 100);
            assertFalse(diagnostics.get(i).toString().contains("private"));
        }
    }
    @Test public void remoteAccountReadAndLocalCredentialApplicationHaveSeparateStages() throws Exception {
        engine.setTestTransport((method, params) -> {
            if (method.equals("account/read")) throw new java.nio.file.AccessDeniedException("/private/path");
            return obj("loginId", "private-attempt");
        });
        handle("auth.login");
        notification("account/login/completed", obj("success", true, "loginId", "private-attempt"));
        loginPreview(0, "login_account_read", "permission_denied");
        engine.setTestTransport((method, params) -> method.equals("account/read")
            ? obj("account", obj("email", "private@example.test")) : obj("loginId", "private-second"));
        handle("auth.login");
        notification("account/login/completed", obj("success", true, "loginId", "private-second"));
        loginPreview(1, "login_account_apply", "file_missing");
    }

    @Test public void backgroundChatFailureAndRecoveryUseTheirOwnLocalScope() throws Exception {
        JSONObject foreground=obj("id","local-A","codexThreadId","remote-A","messages",new org.json.JSONArray());
        JSONObject background=obj("id","local-B","codexThreadId","remote-B","messages",new org.json.JSONArray());
        ((org.json.JSONArray)field("sessions")).put(foreground).put(background);
        field("active",foreground); field("threadId","local-A");
        notification("error",obj("threadId","remote-B","error",obj("message","private")));
        assertEquals("local-B",diagnostics.get(0).optString("_scope"));
        notification("turn/started",obj("threadId","remote-A","turn",obj("id","turn-A")));
        notification("turn/started",obj("threadId","remote-B","turn",obj("id","turn-B")));
        notification("turn/completed",obj("threadId","remote-A","turn",obj("id","turn-A","status","completed")));
        assertEquals("local-A",recoveries.get(0).optString("_scope"));
        notification("turn/completed",obj("threadId","remote-B","turn",obj("id","turn-B","status","completed")));
        assertEquals("local-B",recoveries.get(1).optString("_scope"));
        notification("turn/completed",obj("threadId","unknown","turn",obj("id","turn-C","status","completed")));
        assertEquals(2,recoveries.size());
        // A newer failure removes its running turn. A delayed old success must
        // not clear that newer report merely because the conversation matches.
        notification("turn/started",obj("threadId","remote-B","turn",obj("id","new-failed-turn")));
        notification("turn/completed",obj("threadId","remote-B","turn",obj("id","new-failed-turn","status","failed")));
        notification("turn/completed",obj("threadId","remote-B","turn",obj("id","turn-B","status","completed")));
        assertEquals(2,recoveries.size());
        notification("turn/completed",obj("threadId","remote-A","turn",obj("status","completed")));
        assertEquals(2,recoveries.size());
        JSONObject publicReport=DiagnosticReport.build(diagnostics.get(0),"0.3.6",35,"arm64","other","phone","unknown","unknown");
        assertFalse(publicReport.toString().contains("local-B")); assertFalse(publicReport.has("_scope"));
    }
    private static final class Child extends Process {
        private boolean alive = true;
        public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
        public InputStream getInputStream() { return InputStream.nullInputStream(); }
        public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        public int waitFor() { return 0; }
        public int exitValue() { if (alive) throw new IllegalThreadStateException(); return 0; }
        public boolean isAlive() { return alive; }
        public void destroy() { alive = false; }
    }
}
