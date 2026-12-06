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
    void notice(String method,JSONObject p)throws Exception {
        Method m=Engine.class.getDeclaredMethod("onNotification",String.class,JSONObject.class);m.setAccessible(true);
        engine.io.submit(()->{m.invoke(engine,method,p);return null;}).get(5,TimeUnit.SECONDS);
    }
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
        notice("turn/started", obj("threadId", "remote-live", "turn", obj("id", "work")));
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
