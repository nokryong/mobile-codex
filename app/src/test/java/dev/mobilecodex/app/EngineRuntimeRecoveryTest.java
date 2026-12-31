package dev.mobilecodex.app;

import android.app.Application;
import dev.mobilecodex.app.core.RpcClient;
import dev.mobilecodex.app.core.RuntimeFailure;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

/** Reproduces a send queued ahead of the old transport's disconnect callback. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class)
public class EngineRuntimeRecoveryTest {
    private Engine engine;
    private JSONObject session;
    private static class Child extends Process {
        boolean alive;
        Child(boolean alive) { this.alive = alive; }
        public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
        public InputStream getInputStream() { return InputStream.nullInputStream(); }
        public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        public int waitFor() { return 0; }
        public int exitValue() { if (alive) throw new IllegalThreadStateException(); return 0; }
        public boolean isAlive() { return alive; }
        public void destroy() { alive = false; }
    }
    private Object field(String name) throws Exception {
        Field f = Engine.class.getDeclaredField(name); f.setAccessible(true); return f.get(engine);
    }
    private void field(String name, Object value) throws Exception {
        Field f = Engine.class.getDeclaredField(name); f.setAccessible(true); f.set(engine, value);
    }
    @Before public void setup() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        // A native Android executable is intentionally absent from this unit test.
        app.getApplicationInfo().nativeLibraryDir = new File(app.getCacheDir(), "missing-runtime-test").getAbsolutePath();
        app.getSharedPreferences("projects", 0).edit().clear().commit();
        app.getSharedPreferences("workspace", 0).edit().clear().commit();
        engine = new Engine(app);
        session = obj("id", "local-saved", "sessionVersion", 2, "codexThreadId", "remote-saved",
            "title", "Keep this chat", "workspace", "", "workspaceKey", "", "model", "gpt-6-astra",
            "imageHistoryVersion", 1, "phoneToolsVersion", 1, "consultToolsVersion", 1,
            "messages", array(obj("id", "old-message", "role", "user", "text", "keep history")));
        field("sessions", array(session)); field("active", session); field("threadId", "local-saved");
        field("serverThreadId", "remote-saved"); field("ready", true);
        field("account", obj("type", "chatgpt", "email", "test@example.test"));
    }
    @After public void cleanup() throws Exception {
        RpcClient rpc = (RpcClient) field("rpc"); if (rpc != null) rpc.close();
        engine.io.shutdownNow();
    }
    private RpcClient connection() {
        return new RpcClient(InputStream.nullInputStream(), OutputStream.nullOutputStream(), new RpcClient.Listener() {
            public void notification(String method, JSONObject params) {}
            public void request(Object id, String method, JSONObject params) {}
            public void disconnected(Throwable error) {}
        });
    }
    private void replaceUnavailableTransport(Child child, RpcClient rpc) throws Exception {
        field("process", child); field("rpc", rpc);
        // Exercise production replacement, not a reset helper. Stop at the absent native
        // binary in the test environment; transport cleanup happens before that check.
        Method start = Engine.class.getDeclaredMethod("start", boolean.class, boolean.class);
        start.setAccessible(true);
        try { start.invoke(engine, false, false); fail("No native runtime should launch in this test"); }
        catch (InvocationTargetException expected) { assertTrue(expected.getCause() instanceof IOException); }
        assertEquals("", field("serverThreadId"));
        assertEquals("local-saved", field("threadId"));
        assertSame(session, field("active"));
        assertEquals("keep history", session.getJSONArray("messages").getJSONObject(0).getString("text"));
    }
    @Test public void deadProcessInvalidatesLoadedThreadBeforeDelayedDisconnect() throws Exception {
        @SuppressWarnings("unchecked") Map<String,String> turns = (Map<String,String>)field("runningTurns");
        turns.put("local-saved", "obsolete-turn"); field("turnId", "obsolete-turn"); field("busy", true);
        Child old = new Child(false); RpcClient rpc = connection();
        replaceUnavailableTransport(old, rpc);
        assertTrue(turns.isEmpty()); assertFalse((Boolean)field("busy")); assertEquals("", field("turnId"));
        assertTrue(rpc.isClosed());
        Child replacement = new Child(true); field("process", replacement); field("ready", true);
        engine.codexDisconnected(old, rpc, null, new RuntimeFailure.Tail());
        assertSame(replacement, field("process")); assertTrue(replacement.alive);
    }
    @Test public void closedPipeOnLiveProcessAlsoInvalidatesLoadedThread() throws Exception {
        Child child = new Child(true); RpcClient rpc = connection(); rpc.close();
        replaceUnavailableTransport(child, rpc);
        assertFalse(child.alive);
    }
    @Test public void nextSendResumesSameThreadBeforeTurnAndKeepsHistory() throws Exception {
        replaceUnavailableTransport(new Child(false), connection());
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> {
            calls.add(method);
            if (method.equals("thread/resume")) {
                assertEquals("remote-saved", params.getString("threadId")); return obj();
            }
            if (method.equals("turn/start")) {
                assertEquals(List.of("thread/resume", "turn/start"), calls);
                assertEquals("remote-saved", params.getString("threadId")); return obj("turn", obj("id", "new-turn"));
            }
            throw new AssertionError("Unexpected RPC: " + method);
        });
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        engine.handle("chat.send", obj("text", "continue", "model", "gpt-6-astra"), (r,e) -> {
            if (e == null) result.complete(r); else result.completeExceptionally(e);
        });
        result.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("thread/resume", "turn/start"), calls);
        assertEquals("remote-saved", field("serverThreadId"));
        assertEquals(2, session.getJSONArray("messages").length());
        assertEquals("keep history", session.getJSONArray("messages").getJSONObject(0).getString("text"));
        assertEquals(1, ((JSONArray)field("sessions")).length());
    }
    @Test public void healthyTransportDoesNotDiscardLoadedThreadOrRunningTurn() throws Exception {
        Child child = new Child(true); RpcClient rpc = connection();
        field("process", child); field("rpc", rpc);
        @SuppressWarnings("unchecked") Map<String,String> turns = (Map<String,String>)field("runningTurns");
        turns.put("local-saved", "still-running");
        Method start = Engine.class.getDeclaredMethod("start", boolean.class, boolean.class); start.setAccessible(true);
        start.invoke(engine, false, false);
        assertEquals("remote-saved", field("serverThreadId"));
        assertEquals("still-running", turns.get("local-saved"));
        assertSame(child, field("process")); assertFalse(rpc.isClosed());
    }
    private JSONObject send() throws Exception {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        engine.handle("chat.send", obj("text", "continue", "model", "gpt-6-astra"), (r,e) -> {
            if (e == null) result.complete(r); else result.completeExceptionally(e);
        });
        return result.get(10, TimeUnit.SECONDS);
    }
    private dev.mobilecodex.app.core.DiagnosticFailure.RpcFailure rpcMissing(String message) {
        return new dev.mobilecodex.app.core.DiagnosticFailure.RpcFailure(message, obj("code", -32600));
    }
    @Test public void startupMissingRolloutDoesNotFailTheRuntimeOrEraseLocalHistory() throws Exception {
        field("serverThreadId", ""); String before = session.toString();
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> { calls.add(method); throw rpcMissing("no rollout found for thread id remote-saved"); });
        Method start = Engine.class.getDeclaredMethod("start", boolean.class); start.setAccessible(true);
        start.invoke(engine, true);
        assertEquals(List.of("thread/resume"), calls);
        assertTrue((Boolean)field("ready"));
        assertEquals("", field("serverThreadId"));
        assertEquals(before, session.toString());
    }
    @Test public void emptyMissingRolloutRecoversOnlyAfterSuccessfulTurn() throws Exception {
        session.put("messages", array()); field("serverThreadId", "");
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> {
            calls.add(method);
            return switch (method) {
                case "thread/resume" -> throw rpcMissing("no rollout found for thread id remote-saved");
                case "thread/start" -> obj("thread", obj("id", "replacement"));
                case "turn/start" -> {
                    assertEquals("replacement", params.getString("threadId"));
                    assertEquals("remote-saved", session.getString("codexThreadId"));
                    assertEquals(0, session.getJSONArray("messages").length());
                    yield obj("turn", obj("id", "confirmed"));
                }
                default -> throw new AssertionError(method);
            };
        });
        send();
        assertEquals(List.of("thread/resume", "thread/start", "turn/start"), calls);
        assertEquals("replacement", session.getString("codexThreadId"));
        assertEquals("replacement", field("serverThreadId"));
        assertEquals("local-saved", field("threadId"));
        assertEquals(1, session.getJSONArray("messages").length());
        assertEquals(1, ((JSONArray)field("sessions")).length());
    }
    @Test public void missingHistoryIsPreservedAndNeverImplicitlyTransferred() throws Exception {
        field("serverThreadId", ""); String before = session.toString();
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> { calls.add(method); throw rpcMissing("no rollout found for thread id remote-saved"); });
        try { send(); fail("History must not be silently replaced"); }
        catch (ExecutionException e) { assertTrue(e.getCause().getMessage().contains("보존")); }
        assertEquals(List.of("thread/resume"), calls);
        assertEquals(before, session.toString());
        assertEquals("local-saved", field("threadId"));
    }
    @Test public void cachedThreadMissingResumesSameThreadAndRetriesOnlyOnce() throws Exception {
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> {
            calls.add(method);
            assertEquals("remote-saved", params.getString("threadId"));
            if (method.equals("thread/resume")) return obj();
            if (method.equals("turn/start") && calls.size() == 1) throw rpcMissing("thread not found: remote-saved");
            if (method.equals("turn/start")) return obj("turn", obj("id", "confirmed"));
            throw new AssertionError(method);
        });
        send();
        assertEquals(List.of("turn/start", "thread/resume", "turn/start"), calls);
        assertEquals("remote-saved", session.getString("codexThreadId"));
        assertEquals(2, session.getJSONArray("messages").length());
        assertEquals("keep history", session.getJSONArray("messages").getJSONObject(0).getString("text"));
    }
    @Test public void unrelatedInvalidRequestDoesNotRetry() throws Exception {
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> { calls.add(method); throw rpcMissing("Invalid request: invalid input"); });
        try { send(); fail("expected rejection"); } catch (ExecutionException e) { assertEquals("Invalid request: invalid input", e.getCause().getMessage()); }
        assertEquals(List.of("turn/start"), calls);
        assertEquals(1, session.getJSONArray("messages").length());
        assertEquals("remote-saved", session.getString("codexThreadId"));
    }
    @Test public void failedReplacementDoesNotCommitRemoteOrDuplicateMessage() throws Exception {
        session.put("messages", array()); field("serverThreadId", "");
        List<String> calls = new ArrayList<>();
        engine.setTestTransport((method, params) -> {
            calls.add(method);
            if (method.equals("thread/resume")) throw rpcMissing("no rollout found for thread id remote-saved");
            if (method.equals("thread/start")) return obj("thread", obj("id", "replacement"));
            throw new IOException("transport failed before confirmation");
        });
        try { send(); fail("expected rejection"); } catch (ExecutionException e) { assertEquals("transport failed before confirmation", e.getCause().getMessage()); }
        assertEquals(List.of("thread/resume", "thread/start", "turn/start"), calls);
        assertEquals("remote-saved", session.getString("codexThreadId"));
        assertEquals(0, session.getJSONArray("messages").length());
    }
}
