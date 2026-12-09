package dev.mobilecodex.app;

import android.app.Application;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowBuild;
import static dev.mobilecodex.app.core.Json.obj;
import static dev.mobilecodex.app.core.Texts.t;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, shadows = LinuxLiveStartupTest.HostSymlinks.class)
public class LinuxLiveStartupTest {
    private Application app;
    private Engine engine;
    private LinuxCodexRuntime linuxCodex;
    private Path nativeDir;

    @Implements(Os.class)
    public static class HostSymlinks {
        @Implementation protected static String readlink(String path) throws ErrnoException {
            try { return Files.readSymbolicLink(java.nio.file.Paths.get(path)).toString(); }
            catch (IOException error) { throw new ErrnoException("readlink", OsConstants.ENOENT, error); }
        }
    }

    @Before public void setUp() throws Exception {
        ShadowBuild.setSupportedAbis(new String[]{"arm64-v8a"});
        app = RuntimeEnvironment.getApplication();
        nativeDir = Files.createDirectory(app.getCacheDir().toPath().resolve("voice-runtime-test"));
        app.getApplicationInfo().nativeLibraryDir = nativeDir.toString();
        executable("libcodex.so", """
            printf 'bundled\n' >> "$0.launches"
            while IFS= read -r line; do
              case "$line" in *'"id":'*) ;; *) continue ;; esac
              id=${line#*'"id":'}
              id=${id%%[!0-9]*}
              case "$line" in
                *'"account'*'read"'*) result='{"account":{"type":"chatgpt","email":"fixture@example.test"}}' ;;
                *'listVoices"'*) result='{"voices":{"v3":["cove"]}}' ;;
                *'"thread'*'start"'*) result='{"thread":{"id":"fixture-thread"}}' ;;
                *) result='{}' ;;
              esac
              printf '{"id":%s,"result":%s}\n' "$id" "$result"
            done
            """);
        executable("libproot.so", """
            printf 'linux\n' >> "$0.launches"
            exit 29
            """);
        Files.createFile(nativeDir.resolve("libproot_loader.so"));
        Path aliases = Files.createDirectory(app.getFilesDir().toPath().resolve("runtime-bin"));
        Files.createSymbolicLink(aliases.resolve("codex"), nativeDir.resolve("libcodex.so"));
        Files.createSymbolicLink(aliases.resolve("codex-code-mode-host"), nativeDir.resolve("libcodexmodehostx.so"));
        Path auth = Files.createDirectory(app.getFilesDir().toPath().resolve(".codex")).resolve("auth.json");
        Files.write(auth, obj("tokens", obj("access_token", "synthetic-test-token")).toString().getBytes(StandardCharsets.UTF_8));
        engine = new Engine(app);
        linuxCodex = (LinuxCodexRuntime) field(Engine.class, "linuxCodex").get(engine);
        // Treat bundled developer tools as already unpacked, and keep the unrelated
        // update downloader idle. Startup still performs real selection, spawn and RPC.
        Object devTools = field(Engine.class, "devTools").get(engine);
        field(DevTools.class, "prepared").setBoolean(devTools, true);
        field(LinuxCodexRuntime.class, "checking").setBoolean(linuxCodex, true);
    }

    @After public void tearDown() throws Exception {
        if (engine == null) return;
        try { call("runtime.stop", obj()); }
        finally {
            engine.io.shutdownNow();
            ((ScheduledExecutorService) field(Engine.class, "approvalTimer").get(engine)).shutdownNow();
            ((LinuxRuntime) field(Engine.class, "linux").get(engine)).close();
        }
    }

    @Test public void defaultLiveLaunchesBundledWithLinuxAvailable() throws Exception {
        installLinuxFixture();
        call("linux.enable", obj("enabled", true));
        assertFalse(call("linux.status", obj()).getBoolean("voiceEnabled"));
        assertEquals("cove", call("live.voices", obj()).getJSONObject("voices").getJSONArray("v3").getString(0));
        assertEquals("normal", call("live.start", liveArgs("normal")).getString("key"));
        assertEquals(List.of("bundled"), launches("libcodex.so"));
        assertTrue(launches("libproot.so").isEmpty());
    }

    @Test public void optedInVoiceReportsMissingRootfsMarkerWithoutFallbackUntilRemoved() throws Exception {
        Path marker = readyMarker();
        installLinuxFixture();
        optIn();
        Files.delete(marker);
        JSONObject status = call("linux.status", obj());
        assertTrue(status.getBoolean("voiceEnabled"));
        assertFalse(status.getBoolean("installed"));
        String missing = t("Linux Live에 필요한 Linux 환경을 사용할 수 없습니다. 설치를 복구하거나 Live에 Linux Codex 사용을 꺼 주세요.");
        assertTrue(failure("live.voices", obj()).contains(missing));
        assertTrue(failure("live.start", liveArgs("missing")).contains(missing));
        assertTrue(launches("libcodex.so").isEmpty());
        assertTrue(launches("libproot.so").isEmpty());
        assertFalse(call("linux.remove", obj()).getBoolean("voiceEnabled"));
        assertFalse(app.getSharedPreferences("settings", 0).contains("voiceEnabled"));
        call("live.voices", obj());
        assertEquals(List.of("bundled"), launches("libcodex.so"));
    }

    @Test public void optedInVoiceRejectsARejectedReleaseWithoutFallback() throws Exception {
        Path release = installLinuxFixture();
        optIn();
        linuxCodex.reject(release.toFile());
        assertTrue(failure("live.voices", obj()).contains(t("Linux Live에 사용할 공식 Codex CLI가 없습니다. 설치를 확인하거나 Live에 Linux Codex 사용을 꺼 주세요.")));
        assertTrue(call("linux.status", obj()).getBoolean("voiceEnabled"));
        assertTrue(launches("libcodex.so").isEmpty());
        assertTrue(launches("libproot.so").isEmpty());
    }

    @Test public void optedInVoiceReportsLinuxInitializationFailureWithoutFallback() throws Exception {
        installLinuxFixture();
        optIn();
        assertTrue(failure("live.start", liveArgs("failed")).contains(t("Linux Live에서 공식 Codex를 시작하지 못했습니다.")));
        assertEquals(List.of("linux"), launches("libproot.so"));
        assertTrue(launches("libcodex.so").isEmpty());
        assertNull(linuxCodex.selected());
        assertTrue(call("linux.status", obj()).getBoolean("voiceEnabled"));
    }

    private void optIn() throws Exception {
        call("linux.enable", obj("enabled", true));
        assertTrue(call("linux.voice", obj("enabled", true)).getBoolean("voiceEnabled"));
    }

    private Path readyMarker() { return app.getFilesDir().toPath().resolve("linux/rootfs/.mobile-codex-ready"); }

    private Path installLinuxFixture() throws Exception {
        Path marker = readyMarker();
        Files.createDirectories(marker.getParent());
        try (InputStream input = app.getAssets().open("linux/manifest.json")) {
            String id = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getString("id");
            Files.write(marker, id.getBytes(StandardCharsets.UTF_8));
        }
        Path release = app.getFilesDir().toPath().resolve("codex-linux-releases/0.174.0");
        Path binary = release.resolve("package/vendor/aarch64-unknown-linux-musl/bin/codex");
        Files.createDirectories(binary.getParent());
        Files.createFile(binary);
        Files.write(release.getParent().resolve("current"), "0.174.0".getBytes(StandardCharsets.UTF_8));
        return release;
    }

    private void executable(String name, String body) throws Exception {
        Path file = nativeDir.resolve(name);
        Files.write(file, ("#!/bin/sh\n" + body).getBytes(StandardCharsets.UTF_8));
        assertTrue(file.toFile().setExecutable(true));
    }

    private List<String> launches(String name) throws Exception {
        Path file = nativeDir.resolve(name + ".launches");
        return Files.exists(file) ? Files.readAllLines(file) : List.of();
    }

    private JSONObject liveArgs(String key) {
        return obj("key", key, "sdp", "v=0\r\n", "voice", "cove", "model", "fixture-model");
    }

    private String failure(String action, JSONObject args) throws Exception {
        try { call(action, args); }
        catch (ExecutionException expected) { return expected.getCause().getMessage(); }
        throw new AssertionError(action + " should fail without falling back");
    }

    private JSONObject call(String action, JSONObject args) throws Exception {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        engine.handle(action, args, (value, error) -> {
            if (error == null) result.complete(value); else result.completeExceptionally(error);
        });
        return result.get(10, TimeUnit.SECONDS);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
