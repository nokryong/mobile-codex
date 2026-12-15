package dev.mobilecodex.app;

import android.app.Application;
import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
import org.robolectric.annotation.GraphicsMode;
import static dev.mobilecodex.app.core.Json.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EngineFileContextTest {
    private Context context;
    private Engine engine;
    private File source;

    @Before public void before() throws Exception {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("projects", 0).edit().clear().commit();
        context.getSharedPreferences("workspace", 0).edit().clear().commit();
        context.getSharedPreferences("settings", 0).edit().clear().commit();
        new File(context.getFilesDir(), "sessions.json").delete();
        new File(context.getFilesDir(), "sessions.json.tmp").delete();
        engine = new Engine(context);
        source = new File(new File(context.getFilesDir(), "workspace"), "file-context-test.txt");
        Files.write(source.toPath(), "original".getBytes(StandardCharsets.UTF_8));
    }
    @After public void after() throws Exception {
        engine.io.shutdownNow();
        java.lang.reflect.Field field = Engine.class.getDeclaredField("approvalTimer"); field.setAccessible(true);
        ((ScheduledExecutorService) field.get(engine)).shutdownNow();
        Files.deleteIfExists(source.toPath());
        new File(context.getFilesDir(), "sessions.json").delete();
        new File(context.getFilesDir(), "sessions.json.tmp").delete();
        context.getSharedPreferences("projects", 0).edit().clear().commit();
        context.getSharedPreferences("workspace", 0).edit().clear().commit();
        context.getSharedPreferences("settings", 0).edit().clear().commit();
    }
    private CompletableFuture<JSONObject> request(String action, JSONObject args) {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        engine.handle(action, args, (value, error) -> { if (error == null) result.complete(value); else result.completeExceptionally(error); });
        return result;
    }
    private JSONObject handle(String action, JSONObject args) throws Exception { return request(action, args).get(5, TimeUnit.SECONDS); }
    private void assertStale(CompletableFuture<JSONObject> result) throws Exception {
        try { result.get(5, TimeUnit.SECONDS); fail("stale file operations must fail"); }
        catch (ExecutionException expected) { assertTrue(expected.getCause().getMessage().contains("프로젝트가 바뀌었습니다")); }
    }
    @Test public void worktreeComparisonRequiresExplicitBoundProjectsAndCurrentConversation() throws Exception {
        for (String action : new String[]{"changes.worktree.list", "changes.worktree.preview"}) {
            assertStale(request(action, obj("workspaceKey","elsewhere","expectedThreadId","","destinationKey","other")));
            assertThrows(ExecutionException.class, () -> handle(action, obj("workspaceKey","", "expectedThreadId","", "destinationKey","other")));
            assertThrows(ExecutionException.class, () -> handle(action, obj("workspaceKey","", "expectedThreadId","stale", "destinationKey","other")));
        }
        assertEquals("", handle("state", obj()).getJSONObject("workspace").getString("key"));
    }
    @Test public void scopedFileRequestsRejectAnotherWorkspaceBeforeReadingOrMutating() throws Exception {
        for (String action : new String[]{"files.list", "files.search", "files.searchText", "files.read", "files.mention", "images.read"}) {
            assertStale(request(action, obj("workspaceKey", "another-project", "path", source.getName(), "query", "file-context")));
        }
        JSONObject original = handle("files.read", obj("workspaceKey", "", "path", source.getName()));
        assertStale(request("files.mutate", obj("workspaceKey", "another-project", "operation", "mobile_write", "arguments",
            obj("path", source.getName(), "content", "wrong-project-edit", "expectedSha256", original.getString("sha256")))));
        assertEquals("original", new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8));
        assertEquals("original", handle("files.read", obj("path", source.getName())).getString("content"));
    }
    private static void write(File file, String text) throws Exception {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }
    @Test public void contentsFindLiteralLinesAndOpenableOffsetsWithinTheSelectedFolder() throws Exception {
        File folder = new File(source.getParentFile(), "nested"), hidden = new File(source.getParentFile(), ".git");
        assertTrue(folder.mkdir());
        assertTrue(hidden.mkdir());
        File file = new File(folder, "view.md");
        String body = "preface\r\n한글 😀 a.B a.b\r\nno axb\rfourth A.b\n";
        write(file, body);
        write(new File(folder,".env.json"), "a.b");
        write(new File(hidden,"private.md"), "a.b");
        write(new File(folder,"big.txt"), "a.b" + "x".repeat(WorkspaceTextSearch.FILE_LIMIT));
        Files.write(new File(folder,"binary.txt").toPath(), new byte[]{'a','.','b',0});
        JSONObject result = handle("files.searchText", obj("workspaceKey","","requestId","first","query","A.b"));
        var rows = result.getJSONArray("entries");
        assertEquals(2,rows.length());
        assertEquals(2,rows.getJSONObject(0).getInt("line"));
        assertEquals(4,rows.getJSONObject(1).getInt("line"));
        JSONObject first = rows.getJSONObject(0);
        assertEquals("nested/view.md",first.getString("path"));
        assertEquals("한글 😀 ".length(),first.getInt("column"));
        assertEquals("한글 😀 a.B a.b",first.getString("snippet"));
        assertEquals(handle("files.read",obj("workspaceKey","","path",first.getString("path"))).getString("sha256"), first.getString("sha256"));
        assertTrue(result.getInt("skipped") >= 4);
        assertFalse(result.getBoolean("truncated"));
        assertEquals(1,handle("files.search",obj("workspaceKey","","query","NESTED/view")).getJSONArray("entries").length());
        assertEquals(1,handle("files.search",obj("workspaceKey","","query","nested")).getJSONArray("entries").length());
    }
    @Test public void binaryFilesWithTextExtensionsAlsoConsumeTheSearchBudget() throws Exception {
        byte[] binary = new byte[WorkspaceTextSearch.FILE_LIMIT];
        int count = WorkspaceTextSearch.BYTE_LIMIT / binary.length;
        for (int i = 0; i < count; i++) Files.write(new File(source.getParentFile(), "a-" + i + ".txt").toPath(), binary);
        write(source, "beyond the budget");
        JSONObject result = request("files.searchText", obj("workspaceKey", "", "requestId", "limit",
            "query", "beyond")).get(30, TimeUnit.SECONDS);
        assertEquals(0, result.getJSONArray("entries").length());
        assertEquals(count, result.getInt("skipped"));
        assertTrue(result.getBoolean("truncated"));
    }
    @Test public void contentSearchCapsResultsAndRejectsUnboundedOrUnscopedRequests() throws Exception {
        write(source, ("A".repeat(100) + "needle" + "B".repeat(200) + "\n").repeat(105));
        JSONObject result = handle("files.searchText", obj("workspaceKey","","requestId","second","query","needle"));
        assertTrue(result.getBoolean("truncated"));
        assertEquals(WorkspaceTextSearch.RESULT_LIMIT,result.getJSONArray("entries").length());
        JSONObject first = result.getJSONArray("entries").getJSONObject(0);
        assertTrue(first.getString("snippet").length() < 160);
        assertTrue(first.getString("snippet").startsWith("needle", first.getInt("offset")));
        assertStale(request("files.searchText",obj("query","needle","requestId","third")));
        for (String invalid : new String[]{" ", "one\ntwo", "x".repeat(161)}) {
            try { handle("files.searchText",obj("workspaceKey","","requestId","invalid","query",invalid)); fail(); }
            catch (ExecutionException expected) { assertTrue(expected.getCause().getMessage().contains("160")); }
        }
    }
    @Test public void textSearchYieldsAndHonorsCancellationForOnlyTheMatchingRequest() throws Exception {
        for (int i=0; i<24; i++) write(new File(source.getParentFile(),"page"+i+".txt"),"needle");
        // Queue both requests before the first batch so the cancellation order is deterministic.
        CompletableFuture<Void> gate = new CompletableFuture<>();
        engine.io.execute(gate::join);
        var work = request("files.searchText",obj("workspaceKey","","requestId","batch","query","needle"));
        var cancel = request("files.cancelSearch",obj("requestId","batch"));
        gate.complete(null);
        assertTrue(cancel.get(5, TimeUnit.SECONDS).getBoolean("ok"));
        assertTrue(work.get(5, TimeUnit.SECONDS).getBoolean("cancelled"));
        assertEquals(24,handle("files.searchText",obj("workspaceKey","","requestId","next","query","needle")).getJSONArray("entries").length());
    }
    @Test public void approvingAnOldFileMutationAfterProjectSwitchDoesNotModifyTheOriginalFile() throws Exception {
        CompletableFuture<Engine.Approval> shown = new CompletableFuture<>();
        engine.attach(new Engine.Ui() {
            public void event(String name, JSONObject data) {}
            public void approval(Engine.Approval approval) { shown.complete(approval); }
        });
        JSONObject original = handle("files.read", obj("workspaceKey", "", "path", source.getName()));
        CompletableFuture<JSONObject> mutation = request("files.mutate", obj("workspaceKey", "", "operation", "mobile_write", "arguments",
            obj("path", source.getName(), "content", "pending edit", "expectedSha256", original.getString("sha256"))));
        Engine.Approval approval = shown.get(5, TimeUnit.SECONDS);
        handle("projects.create", obj("name", "Another project"));
        assertFalse(handle("state", obj()).getJSONObject("workspace").getString("key").isEmpty());
        approval.decision.complete(true);
        assertStale(mutation);
        assertEquals("original", new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8));
    }
}
