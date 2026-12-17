package dev.mobilecodex.app;

import android.app.Application;
import android.content.Context;
import android.os.Environment;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowEnvironment;
import static dev.mobilecodex.app.core.Json.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class, shadows = DocumentStoreStorageRootTest.Storage.class)
public class DocumentStoreStorageRootTest {
    @Implements(Environment.class)
    public static class Storage extends ShadowEnvironment {
        static boolean granted;
        @Implementation protected static boolean isExternalStorageManager() { return granted; }
    }

    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Context context;
    private File root;
    private DocumentStore store;

    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("projects", 0).edit().clear().commit();
        context.getSharedPreferences("workspace", 0).edit().clear().commit();
        root = temporary.newFolder("shared").getCanonicalFile();
        ShadowEnvironment.setExternalStorageDirectory(root.toPath());
        Storage.granted = true;
        store = new DocumentStore(context);
    }

    @Test public void rootSupportsCleanupWithoutChangingPrivateWorkspaceOrDeletingContentsOnUnlink() throws Exception {
        File general = store.directDirectory();
        File empty = new File(root, "empty");
        assertTrue(empty.mkdir());
        File keep = new File(root, "keep.txt");
        Files.write(keep.toPath(), new byte[]{65});
        String key = store.selectStorageRoot().getString("key");
        assertTrue(store.projects().getJSONObject(0).getBoolean("storageRoot"));
        assertEquals(root, store.directDirectory());
        assertEquals(root, store.registeredDirectory(key));
        assertEquals(2, store.list("").getJSONArray("entries").length());
        assertEquals("empty", store.search("empty").getJSONArray("entries").getJSONObject(0).getString("path"));
        assertEquals("A", store.read("keep.txt").getString("content"));
        assertThrows(IllegalArgumentException.class, () -> store.list("../"));
        assertThrows(IOException.class, () -> store.prepare("mobile_delete", obj("path", "")));
        DocumentStore.Mutation delete = store.prepare("mobile_delete", obj("path", "empty"));
        store.selectProject("");
        assertEquals(general, store.directDirectory());
        assertFalse(store.codexDirectories().contains(root));
        assertThrows(IOException.class, () -> store.commit(delete));
        assertTrue(empty.exists());
        store.selectProject(key);
        store.commit(store.prepare("mobile_delete", obj("path", "empty")));
        assertFalse(empty.exists());
        store.removeProject(key);
        assertEquals(general, store.directDirectory());
        assertTrue(keep.isFile());
    }

    @Test public void cleanupCannotDeleteFilesAddedWhileAwaitingApproval() throws Exception {
        store.selectStorageRoot();
        File empty = new File(root, "empty");
        assertTrue(empty.mkdir());
        DocumentStore.Mutation delete = store.prepare("mobile_delete", obj("path", "empty"));
        File added = new File(empty, "added.txt");
        Files.write(added.toPath(), new byte[]{42});
        assertTrue(empty.setLastModified(delete.modified));
        assertThrows(IOException.class, () -> store.commit(delete));
        assertTrue(added.isFile());
    }

    private JSONObject call(Engine engine, String action, JSONObject args) throws Exception {
        CompletableFuture<JSONObject> response = new CompletableFuture<>();
        engine.handle(action, args, (value, error) -> {
            if (error == null) response.complete(value);
            else response.completeExceptionally(error);
        });
        return response.get(10, TimeUnit.SECONDS);
    }

    @Test public void engineUsesSameRootForShellAndFileToolsAndIgnoresCallerPaths() throws Exception {
        assertTrue(new File(root, "empty").mkdir());
        Engine engine = new Engine(context);
        try {
            String key = call(engine, "projects.storageRoot", obj("path", "/")).getString("key");
            JSONObject state = call(engine, "state", obj());
            assertTrue(state.getBoolean("directWorkspace"));
            assertEquals(root.getAbsolutePath(), state.getString("cwd"));
            assertEquals(key, state.getJSONObject("workspace").getString("key"));
            JSONObject listing = call(engine, "files.list", obj("workspaceKey", key));
            assertEquals("empty", listing.getJSONArray("entries").getJSONObject(0).getString("path"));
        } finally { engine.io.shutdownNow(); }
    }

    @Test public void permissionLossBlocksPendingOperationsAndRegrantRestoresSameProject() throws Exception {
        Storage.granted = false;
        assertThrows(IOException.class, store::selectStorageRoot);
        assertEquals(0, store.projects().length());
        Storage.granted = true;
        String key = store.selectStorageRoot().getString("key");
        store.renameProject(key, "Phone");
        DocumentStore.Mutation create = store.prepare("mobile_mkdir", obj("path", "pending"));
        Storage.granted = false;
        assertThrows(IOException.class, () -> store.commit(create));
        assertFalse(new File(root, "pending").exists());
        store = new DocumentStore(context);
        assertFalse(store.workspace().getBoolean("available"));
        assertNull(store.directDirectory());
        assertThrows(IOException.class, () -> store.list(""));
        Storage.granted = true;
        assertEquals(root, store.directDirectory());
        assertEquals(key, store.selectStorageRoot().getString("key"));
        assertEquals("Phone", store.workspace().getString("name"));
        assertEquals(1, store.projects().length());
    }
}
