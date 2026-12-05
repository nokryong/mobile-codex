package dev.mobilecodex.app;

import android.app.Application;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Looper;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSpeechRecognizer;
import org.robolectric.shadows.ShadowTextToSpeech;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static dev.mobilecodex.app.core.Json.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={29,35}, application=Application.class)
public class NativeLiveServiceTest {
    static class Rtc implements LiveRtc {
        Listener listener; String answer; boolean muted, closed;
        public void start(Listener listener) { this.listener = listener; }
        public void answer(String sdp) { answer = sdp; }
        public void mute(boolean value) { muted = value; }
        public void close() { closed = true; }
    }
    void idle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static void registerSpeechRecognizer(LiveAudioService service) {
        ResolveInfo result = new ResolveInfo(); result.serviceInfo = new ServiceInfo();
        result.serviceInfo.packageName = "test.speech"; result.serviceInfo.name = "Speech";
        shadowOf(service.getPackageManager()).addResolveInfoForIntent(new Intent(RecognitionService.SERVICE_INTERFACE), result);
    }
    @Test public void nativePeerOwnsSignalingMuteAndCleanupWithoutWebView() {
        var controller = Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service = controller.get(); var rtc = new Rtc(); List<String> calls = new ArrayList<>();
            service.transport = () -> rtc;
            service.backend = (action,args,reply) -> { calls.add(action);
                if (action.equals("live.start")) { assertEquals("native offer",args.optString("sdp")); reply.complete(obj("threadId","thread"),null); }
                else reply.complete(obj(),null);
            };
            var manager = service.getSystemService(AudioManager.class); manager.setMode(AudioManager.MODE_NORMAL);
            service.begin("one",()->{});
            assertEquals(AudioManager.MODE_NORMAL,manager.getMode());
            AtomicInteger replies = new AtomicInteger();
            service.connect(obj("key","one","model","chosen-model"),(result,error)->{assertNull(error); replies.incrementAndGet();});
            assertEquals(AudioManager.MODE_IN_COMMUNICATION,manager.getMode());
            assertNotNull(shadowOf(manager).getLastAudioFocusRequest());
            rtc.listener.offer("native offer"); idle(); assertEquals(1,replies.get());
            service.event("live.event",obj("key","one","method","thread/realtime/sdp","params",obj("sdp","native answer"))); idle();
            assertEquals("native answer",rtc.answer);
            rtc.listener.connection("connected"); rtc.listener.levels(.3,.6,100,200); idle();
            assertTrue(service.snapshot().optBoolean("connected")); assertEquals(200,service.snapshot().optLong("played"));
            service.mute("one",true); assertTrue(rtc.muted); assertEquals(0,service.snapshot().optDouble("input"),0);
            service.stop("stale"); assertFalse(rtc.closed);
            service.stop("one"); assertTrue(rtc.closed); assertNull(LiveAudioService.active());
            assertEquals(AudioManager.MODE_NORMAL,manager.getMode());
            assertEquals(List.of("live.start","live.stop"),calls);
        } finally { controller.destroy(); }
    }
    @Test public void cancellationRejectsPendingStartAndIgnoresLateAudioEvents() {
        var controller = Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service=controller.get(); var rtc=new Rtc(); service.transport=()->rtc;
            List<Engine.Reply> backendReply=new ArrayList<>(); List<String> stopped=new ArrayList<>();
            service.backend=(action,args,reply)->{ if(action.equals("live.start"))backendReply.add(reply); else stopped.add(args.optString("key")); };
            service.begin("one",()->{}); AtomicInteger replies=new AtomicInteger();
            service.connect(obj("key","one"),(result,error)->{assertNotNull(error);replies.incrementAndGet();});
            rtc.listener.offer("offer"); idle(); service.stop("one");
            assertEquals(1,replies.get()); assertTrue(rtc.closed);
            backendReply.get(0).complete(obj("threadId","old"),null);
            rtc.listener.connection("connected"); rtc.listener.levels(1,1,1,1); idle();
            assertEquals("",service.snapshot().optString("key")); assertEquals(1,replies.get());
            assertEquals(List.of("one","one"),stopped);
        } finally { controller.destroy(); }
    }
    @Test public void nativeFailureAndTimeoutReleaseAudioModeAndPendingRequest() {
        var controller=Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service=controller.get(); var rtc=new Rtc(); service.transport=()->rtc; service.backend=(a,p,r)->{};
            service.begin("one",()->{}); AtomicInteger replies=new AtomicInteger();
            service.connect(obj("key","one"),(r,e)->{assertNotNull(e);replies.incrementAndGet();});
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(46));
            assertEquals(1,replies.get()); assertTrue(rtc.closed); assertNull(LiveAudioService.active());
            assertEquals(AudioManager.MODE_NORMAL,service.getSystemService(AudioManager.class).getMode());
        } finally { controller.destroy(); }
    }
    @Test public void oldTransportCannotAffectReplacementSession() {
        var controller=Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service=controller.get(); var old=new Rtc(); service.transport=()->old; service.backend=(a,p,r)->{};
            service.begin("one",()->{}); service.connect(obj("key","one"),(r,e)->{}); service.stop("one");
            var next=new Rtc(); service.transport=()->next; service.begin("two",()->{}); service.connect(obj("key","two"),(r,e)->{});
            old.listener.error("old failure"); old.listener.connection("connected"); idle();
            assertEquals("two",service.snapshot().optString("key")); assertFalse(next.closed);
            next.listener.error("new failure"); idle(); assertTrue(next.closed);
        } finally { controller.destroy(); }
    }
    @Test public void androidSpeechSubmitsOnceAndReadsOnlyItsOwnResultWithAnOfflineVoice() {
        var controller = Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service = controller.get();
            registerSpeechRecognizer(service);
            Voice offline = new Voice("local-test", Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Set.of());
            ShadowTextToSpeech.addVoice(offline);
            ShadowTextToSpeech.addVoice(new Voice("not-installed", Locale.US, Voice.QUALITY_VERY_HIGH,
                Voice.LATENCY_NORMAL, false, Set.of(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)));
            ShadowTextToSpeech.addVoice(new Voice("network-test", Locale.US, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, true, Set.of()));
            List<String> requests = new ArrayList<>();
            service.transport = () -> { throw new AssertionError("Android speech must not open WebRTC"); };
            service.backend = (action, args, reply) -> {
                if (action.equals("live.text")) requests.add(args.optString("text"));
                reply.complete(obj("threadId", "test-thread"), null);
            };
            var manager = service.getSystemService(AudioManager.class);
            service.begin("one", () -> {});
            assertEquals(AudioManager.MODE_NORMAL, manager.getMode());
            service.connect(obj("key", "one", "deviceSpeech", true, "language", "en"), (value, error) -> assertNull(error));
            idle();
            assertEquals(AudioManager.MODE_NORMAL, manager.getMode());
            assertNull(shadowOf(manager).getLastAudioFocusRequest());
            var output = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance());
            assertSame(service, LiveAudioService.active());
            output.getOnInitListener().onInit(TextToSpeech.SUCCESS); idle();
            assertEquals(offline, output.getCurrentVoice());
            var input = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer());
            Bundle transcript = new Bundle();
            transcript.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of("Read free space")));
            input.triggerOnPartialResults(transcript);
            assertTrue(requests.isEmpty());
            input.triggerOnResults(transcript); input.triggerOnResults(transcript); idle();
            assertTrue(input.isDestroyed());
            assertEquals(List.of("Read free space"), requests);
            service.mute("one", true);
            assertEquals("working", service.snapshot().optString("speechPhase"));
            service.mute("one", false);
            assertEquals("working", service.snapshot().optString("speechPhase"));
            service.event("live.event", obj("key", "old", "method", "deviceSpeech.result", "params", obj("text", "stale"))); idle();
            assertTrue(output.getSpokenTextList().isEmpty());
            service.event("live.event", obj("key", "one", "method", "deviceSpeech.result", "params", obj("text", "Available: 124131716 KiB")));
            shadowOf(Looper.getMainLooper()).runOneTask();
            assertEquals("speaking", service.snapshot().optString("speechPhase"));
            service.mute("one", true);
            assertEquals("speaking", service.snapshot().optString("speechPhase"));
            service.mute("one", false);
            assertEquals("speaking", service.snapshot().optString("speechPhase"));
            idle();
            assertEquals(List.of("Available: 124131716 KiB"), output.getSpokenTextList());
            service.stop("one");
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            assertTrue(output.isShutdown());
            assertNull(LiveAudioService.active());
            assertEquals(List.of("Read free space"), requests);
        } finally { controller.destroy(); }
    }
    @Test public void androidSpeechKeepsTheOfflineVoiceErrorAndDoesNotStartRecognition() {
        var controller = Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service = controller.get();
            registerSpeechRecognizer(service);
            ShadowTextToSpeech.addVoice(new Voice("online", Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, true, Set.of()));
            service.backend = (action, args, reply) -> {
                assertNotEquals("live.text", action);
                reply.complete(obj("threadId", "test-thread"), null);
            };
            var previous = ShadowSpeechRecognizer.getLatestSpeechRecognizer();
            service.begin("one", () -> {});
            service.connect(obj("key", "one", "deviceSpeech", true, "language", "en"), (value, error) -> assertNull(error));
            idle();
            var output = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance());
            output.getOnInitListener().onInit(TextToSpeech.SUCCESS); idle();
            assertEquals("unavailable", service.snapshot().optString("speechPhase"));
            String error = service.snapshot().optString("error");
            assertFalse(error.isBlank());
            service.listen("one");
            service.mute("one", true);
            service.mute("one", false);
            idle();
            assertSame(previous, ShadowSpeechRecognizer.getLatestSpeechRecognizer());
            assertEquals(error, service.snapshot().optString("error"));
            service.submitText(obj("key", "one", "text", "Read the disk value"), (value, failure) -> assertNotNull(failure));
        } finally { controller.destroy(); }
    }
    @Test public void typedAndroidSpeechPausesRecognitionAndResetsAfterSubmissionFailure() {
        var controller = Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service = controller.get();
            registerSpeechRecognizer(service);
            ShadowTextToSpeech.addVoice(new Voice("offline", Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Set.of()));
            List<Engine.Reply> submissions = new ArrayList<>();
            service.backend = (action, args, reply) -> {
                if (action.equals("live.text")) {
                    assertEquals("Read the disk value", args.optString("text"));
                    submissions.add(reply);
                } else reply.complete(obj("threadId", "test-thread"), null);
            };
            service.begin("one", () -> {});
            service.connect(obj("key", "one", "deviceSpeech", true, "language", "en"), (value, error) -> assertNull(error));
            idle();
            shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getOnInitListener().onInit(TextToSpeech.SUCCESS); idle();
            var recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer();
            AtomicInteger failures = new AtomicInteger();
            service.submitText(obj("key", "one", "text", "Read the disk value"), (value, error) -> {
                assertNotNull(error);
                failures.incrementAndGet();
            });
            assertTrue(shadowOf(recognizer).isDestroyed());
            assertEquals("working", service.snapshot().optString("speechPhase"));
            service.listen("one");
            assertSame(recognizer, ShadowSpeechRecognizer.getLatestSpeechRecognizer());
            service.submitText(obj("key", "one", "text", "Second task"), (value, error) -> assertNotNull(error));
            assertEquals(1, submissions.size());
            submissions.get(0).complete(null, new IllegalStateException("Fixture failed"));
            idle();
            assertEquals(1, failures.get());
            assertEquals("ready", service.snapshot().optString("speechPhase"));
            assertEquals("Fixture failed", service.snapshot().optString("error"));
            service.listen("one");
            assertNotSame(recognizer, ShadowSpeechRecognizer.getLatestSpeechRecognizer());
        } finally { controller.destroy(); }
    }
    @Test public void staleTypedFailureCannotChangeAReplacementSpeechSession() {
        var controller = Robolectric.buildService(LiveAudioService.class).create();
        try {
            var service = controller.get();
            registerSpeechRecognizer(service);
            ShadowTextToSpeech.addVoice(new Voice("offline", Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Set.of()));
            List<Engine.Reply> submissions = new ArrayList<>();
            service.backend = (action, args, reply) -> {
                if (action.equals("live.text")) submissions.add(reply);
                else reply.complete(obj("threadId", "test-thread"), null);
            };
            for (String key : List.of("old", "new")) {
                service.begin(key, () -> {});
                service.connect(obj("key", key, "deviceSpeech", true, "language", "en"), (value, error) -> assertNull(error));
                idle();
                shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getOnInitListener().onInit(TextToSpeech.SUCCESS); idle();
                if (key.equals("old")) {
                    service.submitText(obj("key", key, "text", "Old task"), (value, error) -> assertNotNull(error));
                    service.stop(key);
                }
            }
            assertEquals(1, submissions.size());
            var currentRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer();
            submissions.get(0).complete(null, new IllegalStateException("Old failure"));
            idle();
            assertSame(currentRecognizer, ShadowSpeechRecognizer.getLatestSpeechRecognizer());
            assertEquals("new", service.snapshot().optString("key"));
            assertEquals("listening", service.snapshot().optString("speechPhase"));
            assertEquals("", service.snapshot().optString("error"));
        } finally { controller.destroy(); }
    }
}
