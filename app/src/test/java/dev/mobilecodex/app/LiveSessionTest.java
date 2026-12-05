package dev.mobilecodex.app;

import android.app.Application;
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
