package dev.mobilecodex.app;

import android.app.Application;
import dev.mobilecodex.app.core.DiagnosticFailure;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.io.File;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class LiveSessionTest {
    Engine engine;
    List<JSONObject> calls = new ArrayList<>();
    JSONObject voiceCatalog;
    @Before public void setup() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        new File(context.getFilesDir(), "sessions.json").delete();
        context.getSharedPreferences("settings",0).edit().clear().commit();
        engine = new Engine(context);
        field("account",obj("type","chatgpt"));
        voiceCatalog = obj("v1",array("cove","sol"),"defaultV1","cove");
        engine.setTestTransport((method,params) -> {
            calls.add(obj("method",method,"params",new JSONObject(params.toString())));
            return switch(method) {
                case "thread/realtime/listVoices" -> obj("voices",voiceCatalog);
                case "thread/start" -> obj("thread",obj("id","remote-live"));
                case "thread/realtime/start", "thread/realtime/stop", "thread/realtime/appendText", "thread/resume" -> obj();
                default -> throw new AssertionError(method);
            };
        });
    }
    @After public void teardown() throws Exception {
        engine.io.shutdownNow();
        Field f=Engine.class.getDeclaredField("approvalTimer");f.setAccessible(true);((ScheduledExecutorService)f.get(engine)).shutdownNow();
    }
    void field(String name,Object value)throws Exception { Field f=Engine.class.getDeclaredField(name);f.setAccessible(true);f.set(engine,value); }
    JSONObject call(String action,JSONObject params)throws Exception {
        CompletableFuture<JSONObject> result=new CompletableFuture<>();
        engine.handle(action,params,(r,e)->{if(e==null)result.complete(r);else result.completeExceptionally(e);});
        return result.get(5,TimeUnit.SECONDS);
    }
    JSONObject args(String key){return obj("key",key,"sdp","v=0\r\n","voice","cove","language","ko","model","selected-model","effort","high");}
    JSONObject params(String method){return calls.stream().filter(c->method.equals(c.optString("method"))).reduce((a,b)->b).orElseThrow().optJSONObject("params");}
    Future<?> enqueueNotice(String method,JSONObject p)throws Exception {
        Method m=Engine.class.getDeclaredMethod("onNotification",String.class,JSONObject.class);m.setAccessible(true);
        return engine.io.submit(()->{m.invoke(engine,method,p);return null;});
    }
    void notice(String method,JSONObject p)throws Exception { enqueueNotice(method,p).get(5,TimeUnit.SECONDS); }
    void fails(String action,JSONObject p)throws Exception {try{call(action,p);fail("must reject");}catch(ExecutionException expected){assertNotNull(expected.getCause());}}
    @Test public void voicePreservesTaskModelEffortAndPermissionPolicy()throws Exception {
        call("live.start",args("one"));
        JSONObject thread=params("thread/start"), live=params("thread/realtime/start");
        assertEquals("selected-model",thread.getString("model"));
        assertEquals("high",thread.getJSONObject("config").getString("model_reasoning_effort"));
        assertEquals("workspace-write",thread.getString("sandbox"));
        assertEquals("v3",live.getString("version"));assertEquals("webrtc",live.getJSONObject("transport").getString("type"));
        assertFalse(live.has("model"));assertFalse(live.getBoolean("clientManagedHandoffs"));
        assertTrue(live.getString("prompt").contains("Korean"));
        assertTrue(thread.getJSONArray("dynamicTools").length()>0);
    }
    private String reopenWithMissingRollout(boolean hasHistory, int errorCode, String reportedRemote) throws Exception {
        String local = call("live.start", args("original")).getString("threadId");
        if (hasHistory) call("live.text", obj("key", "original", "text", "Keep this message"));
        call("live.stop", obj("key", "original"));
        teardown();
        engine = new Engine(RuntimeEnvironment.getApplication());
        field("account", obj("type", "chatgpt"));
        field("processRelease", new File("official-linux"));
        call("chat.resume", obj("id", local));
        calls.clear();
        JSONObject settings = obj("model", "selected-model", "approvalPolicy", "on-request",
            "approvalsReviewer", "auto_review", "sandbox", obj("type", "workspaceWrite", "networkAccess", false,
                "writableRoots", array(), "excludeTmpdirEnvVar", false, "excludeSlashTmp", false));
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/resume" -> {
                    if ("remote-live".equals(params.optString("threadId")))
                        throw new DiagnosticFailure.RpcFailure("no rollout found for thread id " + reportedRemote, obj("code", errorCode));
                    assertEquals("replacement", params.getString("threadId"));
                    yield settings;
                }
                case "thread/start" -> new JSONObject(settings.toString()).put("thread", obj("id", "replacement"));
                case "thread/settings/update", "thread/realtime/start", "thread/realtime/stop" -> obj();
                default -> throw new AssertionError("Unexpected RPC: " + method);
            };
        });
        return local;
    }

    @Test public void reconnectReplacesOnlyAnEmptyMissingRolloutInTheSameChat() throws Exception {
        String local = reopenWithMissingRollout(false, -32600, "remote-live");
        call("live.voices", obj());
        assertFalse(calls.stream().anyMatch(call -> "thread/resume".equals(call.optString("method"))));
        assertEquals(local, call("live.start", args("recovered")).getString("threadId"));
        assertEquals("selected-model", params("thread/start").getString("model"));
        assertTrue(params("thread/start").has("dynamicTools"));
        assertEquals("replacement", params("thread/realtime/start").getString("threadId"));
        call("live.stop", obj("key", "recovered"));
        assertEquals(local, call("live.start", args("reconnected")).getString("threadId"));
        assertEquals("replacement", params("thread/resume").getString("threadId"));
        JSONObject state = call("state", obj());
        assertEquals("chatgpt", state.getJSONObject("account").getString("type"));
        assertEquals(1, state.getJSONArray("sessions").length());
        assertEquals(1, calls.stream().filter(call -> "thread/start".equals(call.optString("method"))).count());
        assertFalse(calls.stream().anyMatch(call -> call.optString("method").startsWith("turn/")));
    }

    @Test public void reconnectPreservesLocalHistoryWhenItsNativeRolloutIsMissing() throws Exception {
        String local = reopenWithMissingRollout(true, -32600, "remote-live");
        ExecutionException error = assertThrows(ExecutionException.class, () -> call("live.start", args("recovered")));
        assertTrue(error.getCause().getMessage().contains("새 대화"));
        JSONObject state = call("state", obj());
        assertEquals(local, state.getString("threadId"));
        assertEquals("Keep this message", state.getJSONArray("messages").getJSONObject(0).getString("text"));
        assertEquals("", state.getJSONObject("live").getString("key"));
        assertFalse(calls.stream().anyMatch(call -> "thread/start".equals(call.optString("method"))));
    }

    @Test public void liveFirstRestoresLegacyImagesBeforeTheLoadedThreadIsReused() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        teardown();
        var stateFile = new File(context.getFilesDir(), "sessions.json").toPath();
        dev.mobilecodex.app.core.Utf8Files.write(stateFile, array(obj("id", "legacy-remote", "title", "Legacy chat",
            "workspace", "", "workspaceKey", "", "model", "selected-model", "imageHistoryVersion", 0,
            "messages", array(obj("id", "old-message", "role", "user", "text", "Keep this message")))).toString());
        engine = new Engine(context);
        field("account", obj("type", "chatgpt"));

        var image = android.graphics.Bitmap.createBitmap(3, 2, android.graphics.Bitmap.Config.ARGB_8888);
        var png = new java.io.ByteArrayOutputStream();
        assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png));
        image.recycle();
        String data = android.util.Base64.encodeToString(png.toByteArray(), android.util.Base64.NO_WRAP);
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/read" -> {
                    assertEquals("legacy-remote", params.getString("threadId"));
                    assertTrue(params.getBoolean("includeTurns"));
                    yield obj("thread", obj("turns", array(obj("id", "old-turn", "items", array(
                        obj("id", "old-image", "type", "imageGeneration", "status", "completed", "result", data))))));
                }
                case "thread/resume", "thread/realtime/start", "thread/realtime/stop" -> {
                    assertEquals("legacy-remote", params.getString("threadId"));
                    yield obj();
                }
                case "turn/start" -> {
                    assertEquals("legacy-remote", params.getString("threadId"));
                    yield obj("turn", obj("id", "next-turn"));
                }
                default -> throw new AssertionError(method);
            };
        });

        call("chat.resume", obj("id", "legacy-remote"));
        assertTrue(calls.isEmpty());
        assertEquals("legacy-remote", call("live.start", args("legacy")).getString("threadId"));
        assertEquals(List.of("thread/realtime/listVoices", "thread/resume", "thread/read", "thread/realtime/start"),
            calls.stream().map(entry -> entry.optString("method")).toList());
        JSONObject restored = call("state", obj());
        assertEquals("legacy-remote", restored.getString("threadId"));
        assertEquals("Keep this message", restored.getJSONArray("messages").getJSONObject(0).getString("text"));
        assertEquals(1, restored.getJSONArray("messages").getJSONObject(1).getJSONArray("images").length());
        JSONObject persisted = new JSONArray(dev.mobilecodex.app.core.Utf8Files.read(stateFile)).getJSONObject(0);
        assertEquals(1, persisted.getInt("imageHistoryVersion"));
        assertEquals(2, persisted.getJSONArray("messages").length());

        call("live.stop", obj("key", "legacy"));
        calls.clear();
        call("chat.send", obj("text", "Continue", "model", "selected-model"));
        assertEquals(List.of("turn/start"), calls.stream().map(entry -> entry.optString("method")).toList());
    }

    @Test public void reconnectDoesNotReplaceTheThreadForAnotherIdOrRpcCode() throws Exception {
        reopenWithMissingRollout(false, -32603, "remote-live");
        fails("live.start", args("different-code"));
        assertFalse(calls.stream().anyMatch(call -> "thread/start".equals(call.optString("method"))));
        // Keep the same local session and substitute just the server error.
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/resume" -> throw new DiagnosticFailure.RpcFailure(
                    "no rollout found for thread id another-thread", obj("code", -32600));
                default -> throw new AssertionError("Unexpected RPC: " + method);
            };
        });
        fails("live.start", args("different-id"));
        assertFalse(calls.stream().anyMatch(call -> "thread/start".equals(call.optString("method"))));
    }

    @Test public void reconnectDoesNotReplaceAnEmptyThreadWhileAccountsAreSwitching() throws Exception {
        reopenWithMissingRollout(false, -32600, "remote-live");
        field("stagedSwitchKey", "another-account");
        fails("live.start", args("wrong-account-scope"));
        assertFalse(calls.stream().anyMatch(call -> "thread/start".equals(call.optString("method"))));
    }

    @Test public void removingAnOptedInLinuxInstallationRestoresBundledLive() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var marker = context.getFilesDir().toPath().resolve("linux/rootfs/.mobile-codex-ready");
        java.nio.file.Files.createDirectories(marker.getParent());
        try (var manifest = context.getAssets().open("linux/manifest.json")) {
            String id = new JSONObject(new String(manifest.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getString("id");
            java.nio.file.Files.write(marker, id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        call("linux.enable", obj("enabled", true));
        assertTrue(call("linux.voice", obj("enabled", true)).getBoolean("voiceEnabled"));
        call("linux.remove", obj());
        assertFalse(call("linux.status", obj()).getBoolean("voiceEnabled"));
        assertFalse(context.getSharedPreferences("settings", 0).contains("voiceEnabled"));
        call("live.start", args("bundled"));
        assertFalse(params("thread/realtime/start").getBoolean("clientManagedHandoffs"));
    }
    @Test public void linuxLiveUpdatesAndVerifiesAnAlreadyLoadedThreadsSettings() throws Exception {
        call("live.start", args("one")); call("live.stop", obj("key", "one"));
        field("processRelease", new File("official-linux"));
        field("permissionMode", "danger-full-access");
        field("approvalMode", "allow-all");
        boolean[] updated = {false};
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/resume" -> updated[0]
                    ? obj("model", "next-model", "sandbox", obj("type", "dangerFullAccess"), "approvalPolicy", "never", "approvalsReviewer", "user")
                    : obj("model", "selection-ignored", "sandbox", obj("type", "workspaceWrite"), "approvalPolicy", "on-request");
                case "thread/settings/update" -> { updated[0] = true; yield obj(); }
                case "thread/realtime/start" -> { assertTrue(updated[0]); yield obj(); }
                default -> throw new AssertionError(method);
            };
        });
        call("live.start", args("two").put("model", "next-model"));
        JSONObject settings = params("thread/settings/update");
        assertEquals("remote-live", settings.getString("threadId"));
        assertEquals("next-model", settings.getString("model"));
        assertEquals("dangerFullAccess", settings.getJSONObject("sandboxPolicy").getString("type"));
        assertEquals("never", settings.getString("approvalPolicy"));
    }
    @Test public void sameTypeLinuxResumeNormalizesRootsAndNetworkAndChecksReviewer() throws Exception {
        call("live.start", args("old")); call("live.stop", obj("key", "old"));
        field("processRelease", new File("official-linux"));
        field("approvalMode", "auto-review");
        JSONObject expected = obj("type", "workspaceWrite", "networkAccess", false, "writableRoots", array(),
            "excludeTmpdirEnvVar", false, "excludeSlashTmp", false);
        boolean[] updated = {false};
        String[] reviewer = {"user"};
        JSONArray[] runtimeRoots = {array()};
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/resume" -> obj("model", "selected-model", "approvalPolicy", "on-request", "approvalsReviewer", reviewer[0],
                    "runtimeWorkspaceRoots", runtimeRoots[0],
                    "sandbox", updated[0] ? expected : obj("type", "workspaceWrite", "networkAccess", true,
                        "writableRoots", array("/unintended"), "excludeTmpdirEnvVar", true, "excludeSlashTmp", true));
                case "thread/settings/update" -> { updated[0] = true; yield obj(); }
                case "thread/realtime/start" -> obj();
                default -> throw new AssertionError(method);
            };
        });
        fails("live.start", args("wrong-reviewer"));
        assertEquals("auto_review", params("thread/settings/update").getString("approvalsReviewer"));
        assertEquals(expected.toString(), params("thread/settings/update").getJSONObject("sandboxPolicy").toString());
        reviewer[0] = "guardian_subagent";
        runtimeRoots[0] = array("/unintended");
        fails("live.start", args("wrong-root"));
        runtimeRoots[0] = array();
        call("live.start", args("matching-reviewer"));
        assertEquals("matching-reviewer", params("thread/realtime/start").getString("realtimeSessionId"));
    }
    @Test public void linuxLiveRejectsAnUnexpectedRuntimeModelBeforeConnectingAudio() throws Exception {
        field("processRelease", new File("official-linux"));
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/start" -> obj("thread",obj("id","remote-live"), "model", "unexpected-model");
                default -> throw new AssertionError(method);
            };
        });
        fails("live.start", args("one"));
        assertFalse(calls.stream().anyMatch(c -> c.optString("method").equals("thread/realtime/start")));
    }
    @Test public void recognizedDeviceSpeechRunsOneExactModelTurnAndReadsItsResult() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var marker = context.getFilesDir().toPath().resolve("linux/rootfs/.mobile-codex-ready");
        java.nio.file.Files.createDirectories(marker.getParent());
        try (var manifest = context.getAssets().open("linux/manifest.json")) {
            String id = new JSONObject(new String(manifest.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getString("id");
            java.nio.file.Files.write(marker, id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        context.getSharedPreferences("settings", 0).edit().putBoolean("voiceEnabled", true).commit();
        field("processRelease", new File("official-linux"));
        List<String> spoken = new ArrayList<>();
        field("ui", new Engine.Ui() {
            @Override public void event(String name, JSONObject data) {
                if ("live.event".equals(name) && "deviceSpeech.result".equals(data.optString("method")))
                    spoken.add(data.optJSONObject("params").optString("text"));
            }
            @Override public void approval(Engine.Approval approval) { }
        });
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/start" -> obj("thread", obj("id", "remote-live"), "model", "selected-model",
                    "sandbox", obj("type", "workspaceWrite", "networkAccess", false, "writableRoots", array(),
                        "excludeTmpdirEnvVar", false, "excludeSlashTmp", false), "approvalPolicy", "on-request", "approvalsReviewer", "auto_review");
                case "thread/resume" -> obj();
                case "turn/start" -> obj("turn", obj("id", "one-turn"));
                default -> throw new AssertionError(method);
            };
        });
        JSONObject request = args("device").put("deviceSpeech", true).put("language", "en");
        request.remove("sdp");
        call("live.start", request);
        notice("thread/realtime/closed", obj("threadId", "remote-live"));
        notice("thread/realtime/error", obj("threadId", "remote-live", "message", "Previous transport error"));
        notice("thread/realtime/item/completed", obj("threadId", "remote-live", "item",
            obj("id", "old-tail", "type", "transcriptSegment", "role", "user", "text", "Old canonical tail")));
        JSONObject state = call("state", obj());
        assertEquals("device", state.getJSONObject("live").getString("key"));
        assertEquals("Old canonical tail", state.getJSONArray("messages").getJSONObject(0).getString("text"));
        call("live.text", obj("key", "device", "text", "Read the disk value"));
        fails("live.text", obj("key", "device", "text", "Duplicate while busy"));
        assertEquals("selected-model", params("turn/start").getString("model"));
        assertFalse(params("thread/start").getString("developerInstructions").contains("read aloud as written"));
        assertEquals("Read the disk value", params("turn/start").getJSONArray("input").getJSONObject(0).getString("text"));
        assertTrue(params("turn/start").getJSONArray("input").getJSONObject(1).getString("text").contains("Respond in English"));
        notice("turn/started", obj("threadId", "remote-live", "turn", obj("id", "one-turn")));
        notice("item/completed", obj("threadId", "remote-live", "turnId", "one-turn", "item",
            obj("id", "actual-result", "type", "agentMessage", "phase", "final_answer", "text", "124131716 KiB")));
        assertTrue(spoken.isEmpty());
        notice("turn/completed", obj("threadId", "remote-live", "turn", obj("id", "one-turn", "status", "completed")));
        call("live.stop", obj("key", "device"));
        assertEquals(List.of("124131716 KiB"), spoken);
        assertEquals(1, calls.stream().filter(c -> c.optString("method").equals("turn/start")).count());
        assertFalse(calls.stream().anyMatch(c -> c.optString("method").startsWith("thread/realtime/")));
        call("chat.send", obj("text", "Now write a longer response.", "model", "selected-model"));
        assertFalse(params("thread/resume").getString("developerInstructions").contains("read aloud as written"));
        JSONArray chatInput = params("turn/start").getJSONArray("input");
        assertEquals("Now write a longer response.", chatInput.getJSONObject(0).getString("text"));
        assertFalse(chatInput.toString().contains("For this reply only"));
    }
    @Test public void linuxLiveSpeaksOnlyTheCompletedTurnAnswer() throws Exception {
        field("processRelease", new File("official-linux"));
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/start" -> obj("thread", obj("id", "remote-live"), "model", "selected-model",
                    "sandbox", obj("type", "workspaceWrite", "networkAccess", false, "writableRoots", array(),
                        "excludeTmpdirEnvVar", false, "excludeSlashTmp", false), "approvalPolicy", "on-request", "approvalsReviewer", "auto_review");
                case "thread/realtime/start", "thread/realtime/appendSpeech" -> obj();
                default -> throw new AssertionError(method);
            };
        });
        call("live.start", args("one"));
        assertTrue(params("thread/realtime/start").getBoolean("clientManagedHandoffs"));
        assertEquals("selected-model", call("state", obj()).getJSONObject("live").getString("model"));
        notice("turn/started", obj("threadId", "remote-live", "turn", obj("id", "work")));
        notice("model/rerouted", obj("threadId", "remote-live", "turnId", "old-work", "toModel", "old-model"));
        assertEquals("", call("state", obj()).getJSONObject("live").getString("reroutedModel"));
        notice("model/rerouted", obj("threadId", "remote-live", "turnId", "work", "toModel", "new-model"));
        assertEquals("new-model", call("state", obj()).getJSONObject("live").getString("reroutedModel"));
        notice("item/completed", obj("threadId", "remote-live", "turnId", "work", "item",
            obj("id", "guess", "type", "agentMessage", "phase", "commentary", "text", "Checking now")));
        notice("item/completed", obj("threadId", "remote-live", "turnId", "work", "item",
            obj("id", "result", "type", "agentMessage", "phase", "final_answer", "text", "Five minutes")));
        assertFalse(calls.stream().anyMatch(c -> c.optString("method").equals("thread/realtime/appendSpeech")));
        JSONObject completion = obj("threadId", "remote-live", "turn", obj("id", "work", "status", "completed"));
        notice("turn/completed", completion);
        notice("turn/completed", completion);
        assertEquals("Five minutes", params("thread/realtime/appendSpeech").getString("text"));
        assertEquals(1, calls.stream().filter(c -> c.optString("method").equals("thread/realtime/appendSpeech")).count());
    }
    @Test public void stoppingVoiceDoesNotInterruptTaskAndStaleStopsCannotEndReplacement()throws Exception {
        call("live.start",args("one"));call("live.stop",obj("key","one"));
        call("live.start",args("two"));int count=calls.size();
        call("live.stop",obj("key","one"));assertEquals(count,calls.size());
        assertEquals("two",call("state",obj()).getJSONObject("live").getString("key"));
        assertFalse(calls.stream().anyMatch(c->c.optString("method").equals("turn/interrupt")));
    }
    private static final String LIST_SHELLS = "thread/backgroundTerminals/list";
    private static final String STOP_SHELL = "thread/backgroundTerminals/terminate";
    private static JSONObject shell(String thread, String turn, String item, String process, String source) {
        return obj("threadId", thread, "turnId", turn, "item",
            obj("id", item, "type", "commandExecution", "source", source, "processId", process));
    }
    private static JSONObject terminal(String item, String process) {
        return obj("itemId", item, "processId", process);
    }
    private long stopRequests() {
        return calls.stream().filter(call -> STOP_SHELL.equals(call.optString("method"))).count();
    }
    private void beginLinuxShellTest(Engine.TestTransport stopTransport) throws Exception {
        field("processRelease", new File("official-linux"));
        field("approvalMode", "auto-review");
        engine.setTestTransport((method, params) -> {
            calls.add(obj("method", method, "params", params));
            return switch (method) {
                case "thread/realtime/listVoices" -> obj("voices", voiceCatalog);
                case "thread/start" -> obj("thread", obj("id", "remote-live"), "model", "selected-model",
                    "sandbox", obj("type", "workspaceWrite", "networkAccess", false, "writableRoots", array(),
                        "excludeTmpdirEnvVar", false, "excludeSlashTmp", false),
                    "approvalPolicy", "on-request", "approvalsReviewer", "auto_review");
                case "thread/realtime/start", "thread/realtime/stop", "thread/realtime/appendSpeech" -> obj();
                default -> stopTransport.call(method, params);
            };
        });
        call("live.start", args("linux"));
        notice("turn/started", obj("threadId", "remote-live", "turn", obj("id", "work")));
    }
    @Test public void linuxLiveStopMatchesOnlyAnExactCurrentStartupItemAndProcess() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> obj("data", array(terminal("old", "201"), terminal("current", "202"),
                terminal("user", "203"), terminal("poll", "204"), terminal("other-thread", "205"), terminal("second", "206")));
            case STOP_SHELL -> obj("terminated", true);
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "old-turn", "old", "201", "unifiedExecStartup"));
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        notice("item/started", shell("remote-live", "work", "user", "203", "userShell"));
        notice("item/started", shell("remote-live", "work", "poll", "204", "unifiedExecInteraction"));
        notice("item/started", shell("old-remote", "work", "other-thread", "205", "unifiedExecStartup"));
        notice("item/started", shell("remote-live", "work", "second", "206", "unifiedExecStartup"));
        call("chat.stop", obj());
        assertEquals("work", params("turn/interrupt").getString("turnId"));
        assertEquals("remote-live", params(STOP_SHELL).getString("threadId"));
        assertEquals(List.of("202", "206"), calls.stream().filter(call -> STOP_SHELL.equals(call.optString("method")))
            .map(call -> call.optJSONObject("params").optString("processId")).collect(java.util.stream.Collectors.toList()));
        assertEquals("linux", call("state", obj()).getJSONObject("live").getString("key"));
    }
    @Test public void linuxLiveStopIncludesStartupNotificationQueuedBeforeInterruptReply() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> {
                enqueueNotice("item/started", shell("remote-live", "work", "late", "202", "unifiedExecStartup"));
                enqueueNotice("turn/completed", obj("threadId", "remote-live", "turn", obj("id", "work", "status", "interrupted")));
                yield obj();
            }
            case LIST_SHELLS -> obj("data", array(terminal("late", "202")));
            case STOP_SHELL -> obj("terminated", true);
            default -> throw new AssertionError(method);
        });
        call("chat.stop", obj());
        assertEquals(1, stopRequests());
        assertEquals("202", params(STOP_SHELL).getString("processId"));
    }
    @Test public void linuxLiveStopRejectsAnUnmatchedProcessIdentity() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> obj("data", array(terminal("current", "replace"), terminal("different", "202")));
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        fails("chat.stop", obj());
        assertEquals(0, stopRequests());
    }
    @Test public void linuxLiveStopDoesNotTerminateAfterANewerTurnStarts() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> {
                enqueueNotice("turn/started", obj("threadId", "remote-live", "turn", obj("id", "new")));
                yield obj("data", array(terminal("current", "202")));
            }
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        fails("chat.stop", obj());
        engine.io.submit(() -> null).get(5, TimeUnit.SECONDS);
        assertEquals(0, stopRequests());
    }
    @Test public void linuxLiveStopDoesNotTerminateAfterTheAudioSessionCloses() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> {
                engine.handle("live.stop", obj("key", "linux"), (value, error) -> {});
                yield obj("data", array(terminal("current", "202")));
            }
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        fails("chat.stop", obj());
        assertEquals(0, stopRequests());
    }
    private void queueInvalidationDuringFirstTermination(boolean closeLive, boolean hasSecondTerminal) throws Exception {
        List<String> terminated = new ArrayList<>();
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> obj("data", hasSecondTerminal
                ? array(terminal("first", "202"), terminal("second", "203"))
                : array(terminal("first", "202")));
            case STOP_SHELL -> {
                String processId = params.getString("processId");
                terminated.add(processId);
                if ("202".equals(processId)) {
                    if (closeLive) engine.handle("live.stop", obj("key", "linux"), (value, error) -> {});
                    else enqueueNotice("turn/started", obj("threadId", "remote-live", "turn", obj("id", "new")));
                }
                yield obj("terminated", true);
            }
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "first", "202", "unifiedExecStartup"));
        if (hasSecondTerminal)
            notice("item/started", shell("remote-live", "work", "second", "203", "unifiedExecStartup"));
        ExecutionException failure = assertThrows(ExecutionException.class, () -> call("chat.stop", obj()));
        assertTrue(failure.getCause() instanceof java.io.IOException);
        JSONObject state = call("state", obj());
        if (closeLive) assertEquals("", state.getJSONObject("live").getString("key"));
        else assertEquals("new", state.getString("turnId"));
        assertEquals(List.of("202"), terminated);
    }
    @Test public void linuxLiveStopYieldsToANewerTurnBetweenTerminations() throws Exception {
        queueInvalidationDuringFirstTermination(false, true);
    }
    @Test public void linuxLiveStopYieldsToSessionClosureBetweenTerminations() throws Exception {
        queueInvalidationDuringFirstTermination(true, true);
    }
    @Test public void linuxLiveStopChecksSessionIdentityAfterTheFinalTermination() throws Exception {
        queueInvalidationDuringFirstTermination(true, false);
    }
    @Test public void linuxLiveStopDoesNotListTerminalsAfterAnUncertainInterrupt() throws Exception {
        beginLinuxShellTest((method, params) -> {
            if (method.equals("turn/interrupt")) throw new java.io.IOException("No response");
            throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        fails("chat.stop", obj());
        assertFalse(calls.stream().anyMatch(call -> LIST_SHELLS.equals(call.optString("method"))));
        assertEquals(0, stopRequests());
    }
    @Test public void linuxLiveStopSurfacesATerminationRefusalWithoutRetry() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> obj("data", array(terminal("current", "202")));
            case STOP_SHELL -> obj("terminated", false);
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        fails("chat.stop", obj());
        assertEquals(1, stopRequests());
    }
    @Test public void linuxLiveStopDoesNotRetryAnUncertainProcessWhenTheListRepeatsIt() throws Exception {
        beginLinuxShellTest((method, params) -> switch (method) {
            case "turn/interrupt" -> obj();
            case LIST_SHELLS -> obj("data", array(terminal("current", "202"), terminal("current", "202")));
            case STOP_SHELL -> throw new java.io.IOException("No termination reply");
            default -> throw new AssertionError(method);
        });
        notice("item/started", shell("remote-live", "work", "current", "202", "unifiedExecStartup"));
        fails("chat.stop", obj());
        assertEquals(1, stopRequests());
    }
    @Test public void unsupportedVoiceIsRejectedBeforeCreatingThread()throws Exception {
        fails("live.start",args("one").put("voice","invented-voice"));
        assertFalse(calls.stream().anyMatch(c->c.optString("method").equals("thread/start")));
    }
    @Test public void newVoiceIsAcceptedFromV3Catalog()throws Exception {
        voiceCatalog.put("v3",array("cove","hanul","haetsal"));
        call("live.start",args("one").put("voice","hanul"));
        assertEquals("hanul",params("thread/realtime/start").getString("voice"));
    }
    @Test public void v1OnlyVoiceIsRejectedWhenV3CatalogIsPresent()throws Exception {
        voiceCatalog.put("v3",array("cove","hanul","haetsal"));
        fails("live.start",args("one").put("voice","sol"));
        assertFalse(calls.stream().anyMatch(c->c.optString("method").equals("thread/start")));
    }
    @Test public void emptyV3CatalogFallsBackToLegacyVoices()throws Exception {
        voiceCatalog.put("v3",array());
        call("live.start",args("one").put("voice","sol"));
        assertEquals("sol",params("thread/realtime/start").getString("voice"));
    }
    @Test public void activeVoiceBlocksCompetingSendAndPermissionChanges()throws Exception {
        call("live.start",args("one"));
        fails("chat.send",obj("text","other"));fails("permissions.set",obj("mode","danger-full-access"));
        fails("live.text",obj("key","stale","text","hello"));
        call("live.text",obj("key","one","text","hello"));
        assertEquals("remote-live",params("thread/realtime/appendText").getString("threadId"));
    }
    @Test public void canonicalTranscriptTailPersistsAfterStopAndIsDeduplicated()throws Exception {
        call("live.start",args("one"));call("live.stop",obj("key","one"));
        JSONObject event=obj("threadId","remote-live","item",obj("id","speech-1","type","transcriptSegment","role","user","text","remember this"));
        notice("thread/realtime/item/completed",event);notice("thread/realtime/item/completed",event);
        assertEquals(1,call("state",obj()).getJSONArray("messages").length());
        JSONArray disk=new JSONArray(dev.mobilecodex.app.core.Utf8Files.read(new File(RuntimeEnvironment.getApplication().getFilesDir(),"sessions.json").toPath()));
        assertEquals("remember this",disk.getJSONObject(0).getJSONArray("messages").getJSONObject(0).getString("text"));
    }
    @Test public void switchingChatEndsOnlyVoiceAndLateErrorsDoNotCloseAnotherThread()throws Exception {
        call("live.start",args("one"));call("chat.new",obj("workspaceKey",""));
        assertEquals("remote-live",params("thread/realtime/stop").getString("threadId"));
        assertEquals("",call("state",obj()).getJSONObject("live").getString("key"));
    }
    @Test public void protocolFailureDoesNotLeaveActiveVoice()throws Exception {
        call("live.start",args("one"));
        notice("thread/realtime/error",obj("threadId","remote-live","message","not entitled"));
        assertEquals("",call("state",obj()).getJSONObject("live").getString("key"));
        assertFalse(calls.stream().anyMatch(c->c.optString("method").equals("turn/start")));
    }
}
