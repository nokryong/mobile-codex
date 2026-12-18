package dev.mobilecodex.app;

import static dev.mobilecodex.app.core.Texts.t;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.os.Environment;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import dev.mobilecodex.app.core.DiagnosticFailure.InputRejected;
import dev.mobilecodex.app.core.ProjectRegistry;
import static dev.mobilecodex.app.core.ProjectRegistry.STORAGE_URI;
import dev.mobilecodex.app.core.WorkspacePath;
import static dev.mobilecodex.app.core.Json.*;

/** SAF trees, the private workspace and an explicitly connected shared storage root. */
public final class DocumentStore {
    public static final int TEXT_LIMIT = 1024 * 1024;
    private static final int BACKUP_LIMIT = 32 * 1024 * 1024;
    private final Context context;
    private Uri tree;
    private String label = "Codex";
    private ProjectRegistry projects;
    private final File backups, generalRoot;
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS};

    public DocumentStore(Context context) {
        this.context = context;
        backups = new File(context.getFilesDir(), "recovery");
        backups.mkdirs();
        // Preserve the long-standing physical workspace path so an upgrade never
        // hides or moves existing files. "Codex" is its user-facing name.
        generalRoot = new File(context.getFilesDir(), "workspace");
        generalRoot.mkdirs();
        String registry = context.getSharedPreferences("projects", 0).getString("registry", "");
        projects = ProjectRegistry.fromJson(registry);
        // Migrate the old single-folder preference into the multi-project registry once.
        String saved = context.getSharedPreferences("workspace", 0).getString("uri", "");
        boolean legacyDeferred = false;
        if (registry.isBlank() && !saved.isEmpty()) {
            try {
                Uri uri = Uri.parse(saved); Node node = query(documentUri(uri));
                ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
                staged.put(uri.toString(), node.name, WorkspacePath.hash(uri.toString())); projects = staged;
            } catch (Exception ignored) { legacyDeferred = true; }
        }
        if (!legacyDeferred && (registry.isBlank() || !dev.mobilecodex.app.core.Json.parse(registry).has("identities"))) {
            android.content.SharedPreferences.Editor migration = context.getSharedPreferences("projects", 0).edit();
            if (!registry.isBlank()) migration.putString("registry-before-identities-v1", registry);
            if (!migration.putString("registry", projects.toJson()).commit())
                throw new IllegalStateException(t("프로젝트 목록 변경을 저장하지 못했습니다."));
        }
        if (!legacyDeferred && !registry.isBlank() && dev.mobilecodex.app.core.Json.parse(registry).has("identities")
            && !dev.mobilecodex.app.core.Json.parse(registry).optJSONObject("identities").has("history")) {
            if (!context.getSharedPreferences("projects", 0).edit().putString("registry-before-portable-v1", registry)
                .putString("registry", projects.toJson()).commit()) throw new IllegalStateException(t("프로젝트 목록 변경을 저장하지 못했습니다."));
        }
        try { activate(projects.selected()); } catch (Exception ignored) { tree = null; }
    }
    public synchronized JSONObject select(Uri uri) throws Exception { return select(uri, ""); }
    boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
            && context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    private File storageRoot() throws IOException {
        if (!hasStorageAccess()) throw new IOException(t("내장 저장소를 연결하려면 기기 파일 접근을 허용해 주세요."));
        File root = Environment.getExternalStorageDirectory().getCanonicalFile();
        if (root.getParentFile() == null || !root.isDirectory() || !root.canRead())
            throw new IOException(t("작업 폴더를 열 수 없습니다."));
        return root;
    }
    private static boolean isStorage(ProjectRegistry.Project project) {
        return project != null && STORAGE_URI.equals(project.uri);
    }
    public synchronized JSONObject selectStorageRoot() throws Exception {
        storageRoot();
        ProjectRegistry.Project existing = projects.storageProject();
        if (existing != null) return selectProject(existing.key);
        // A user may have changed the original project's folder. Never rebind its chats.
        String key = WorkspacePath.hash(STORAGE_URI);
        if (projects.get(key) != null) key = WorkspacePath.hash(UUID.randomUUID().toString());
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        staged.put(STORAGE_URI, t("내장 저장소"), key);
        commitProjects(staged);
        tree = null;
        label = projects.displayName(key);
        return workspace();
    }
    /** Registers a new project or reconnects the stable project key to a replacement SAF URI. */
    public synchronized JSONObject select(Uri uri, String projectKey) throws Exception {
        if (!"content".equals(uri.getScheme()) || !DocumentsContract.isTreeUri(uri))
            throw new IllegalArgumentException(t("폴더를 선택해 주세요."));
        Node selected = query(documentUri(uri));
        if (!selected.directory()) throw new IOException(t("폴더가 아닙니다."));
        String stableKey = projectKey == null || projectKey.isBlank() ? WorkspacePath.hash(uri.toString()) : projectKey;
        ProjectRegistry.Project existing = projects.get(stableKey);
        String displayName = existing == null ? selected.name : existing.name;
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        staged.put(uri.toString(), displayName, stableKey);
        commitProjects(staged);
        tree = uri;
        label = displayName;
        context.getSharedPreferences("workspace", 0).edit().putString("uri", uri.toString()).apply();
        return workspace();
    }
    /** Switches among stored projects without asking Android's picker again. Empty selects general chat. */
    public synchronized JSONObject selectProject(String key) throws Exception {
        key = key == null ? "" : key;
        // Old callbacks or sessions can still mention a tombstoned binding. It is
        // now the general workspace rather than a detached pseudo-project.
        if (projects.removed(key)) key = "";
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        staged.select(key);
        commitProjects(staged);
        ProjectRegistry.Project project = projects.selected();
        tree = null; label = project == null ? "Codex" : project.name;
        try { activate(project); } catch (Exception ignored) { tree = null; }
        return workspace();
    }
    public synchronized JSONArray projects() { return projects.entries(this::available); }
    public synchronized String projectId(String key) { return projects.projectId(key); }
    public synchronized JSONObject exportProject(String key) { return projects.exportProject(key); }
    public synchronized JSONObject previewProjects(String raw) {
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        JSONObject result = staged.importProjects(raw);
        return obj("result", result, "projects", staged.entries(this::available), "token", WorkspacePath.hash(projects.toJson() + "\n" + raw));
    }
    public synchronized JSONObject importProjects(String raw, String token) throws IOException {
        if (!WorkspacePath.hash(projects.toJson() + "\n" + raw).equals(token)) throw new IllegalArgumentException(t("프로젝트 목록이 변경되었습니다. 다시 가져와 주세요."));
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson()); staged.importProjects(raw);
        commitProjects(staged);
        if (!projects.selectedKey().isBlank()) label = projects.displayName(projects.selectedKey());
        return obj("projects", projects(), "workspace", workspace());
    }
    public synchronized JSONObject createProject(String name) throws IOException {
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        staged.createUnbound(name);
        commitProjects(staged);
        tree = null; label = projects.displayName(projects.selectedKey());
        return workspace();
    }
    public synchronized JSONObject mergeProjects(String sourceKey, String targetKey) throws IOException {
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        String projectId = staged.merge(sourceKey, targetKey);
        commitProjects(staged);
        if (!projects.selectedKey().isBlank()) label = projects.displayName(projects.selectedKey());
        return obj("projectId", projectId, "projects", projects());
    }
    public synchronized JSONObject preferProject(String key) throws IOException {
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        staged.prefer(key);
        commitProjects(staged);
        return obj("projects", projects());
    }
    private void commitProjects(ProjectRegistry staged) throws IOException {
        if (!context.getSharedPreferences("projects", 0).edit().putString("registry", staged.toJson()).commit())
            throw new IOException(t("프로젝트 목록 변경을 저장하지 못했습니다."));
        projects = staged;
    }
    /** Removes only the registry entry. The underlying SAF folder and its files are untouched. */
    public synchronized JSONObject removeProject(String key) throws IOException {
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        boolean current = key != null && key.equals(projects.selectedKey());
        ProjectRegistry.Project removed = staged.remove(key);
        commitProjects(staged);
        if (current) { tree = null; label = "Codex"; }
        return obj("key", removed.key, "name", removed.name);
    }
    /** Persists a display-name change without renaming the physical folder or changing its key. */
    public synchronized JSONObject renameProject(String key, String name) throws IOException {
        ProjectRegistry staged = ProjectRegistry.fromJson(projects.toJson());
        ProjectRegistry.Project renamed = staged.rename(key, name);
        commitProjects(staged);
        if (!projects.selectedKey().isBlank()) label = projects.displayName(projects.selectedKey());
        return obj("key", renamed.key, "name", renamed.name);
    }
    public synchronized String restoreProjectKey(String sessionId, String oldKey, String oldName) {
        String before = projects.toJson();
        ProjectRegistry staged = ProjectRegistry.fromJson(before);
        String key = staged.restoreLegacyKey(sessionId, oldKey, oldName);
        if (!before.equals(staged.toJson())) {
            try { commitProjects(staged); }
            catch (IOException error) { throw new IllegalStateException(error.getMessage(), error); }
        }
        return key;
    }
    private Uri documentUri(Uri value) {
        return DocumentsContract.buildDocumentUriUsingTree(value, DocumentsContract.getTreeDocumentId(value));
    }
    private boolean available(ProjectRegistry.Project project) {
        if (project == null) return true;
        if (project.uri.isBlank()) return false;
        if (isStorage(project)) {
            try { storageRoot(); return true; }
            catch (IOException | SecurityException ignored) { return false; }
        }
        try {
            Uri uri = Uri.parse(project.uri);
            for (android.content.UriPermission permission : context.getContentResolver().getPersistedUriPermissions())
                if (permission.isReadPermission() && permission.getUri().equals(uri)) return true;
        } catch (Exception ignored) { }
        return false;
    }
    private void activate(ProjectRegistry.Project project) throws Exception {
        if (isStorage(project)) { tree = null; label = project.name; return; }
        if (project == null || !available(project)) return;
        Uri uri = Uri.parse(project.uri); Node selected = query(documentUri(uri));
        if (!selected.directory()) throw new IOException(t("폴더가 아닙니다."));
        tree = uri; label = project.name;
    }
    public synchronized JSONObject workspace() {
        ProjectRegistry.Project project = projects.selected();
        if (project == null) return obj("selected", false, "name", "Codex", "key", "", "projectId", "",
            "hasLocalFolder", true, "available", generalAvailable(), "defaultWorkspace", true);
        return obj("selected", true, "name", projects.displayName(project.key),
            "key", project == null ? "" : project.key, "projectId", project == null ? "" : projects.projectId(project.key),
            "hasLocalFolder", !project.uri.isBlank(), "available", (isStorage(project) || tree != null) && available(project));
    }
    public synchronized String key() { return projects.selectedKey(); }
    public synchronized void requireWorkspaceAvailable() throws IOException {
        ProjectRegistry.Project project = projects.selected();
        if (isStorage(project)) { storageRoot(); return; }
        if (project == null) {
            if ((!generalRoot.isDirectory() && !generalRoot.mkdirs()) || !generalRoot.canRead())
                throw new IOException(t("Codex 작업 폴더를 열 수 없습니다."));
            safeGeneralRoot();
            return;
        }
        if (project != null) {
            try {
                if (tree == null || !available(project) || !query(documentUri(tree)).directory())
                    throw new IOException(t("작업 폴더를 열 수 없습니다."));
            } catch (Exception e) {
                tree = null;
                throw new IOException(t("이 프로젝트 폴더에 접근할 수 없습니다. 프로젝트에서 폴더를 다시 연결해 주세요."), e);
            }
        }
    }
    /** Makes a project-relative mention reachable by Codex, copying SAF-only files into app storage. */
    synchronized JSONObject mention(String path, AttachmentStore attachments) throws Exception {
        if (localSelected()) {
            File value = local(path);
            if (!value.isFile()) throw new IOException(value.isDirectory() ? t("폴더는 대화에 첨부할 수 없습니다.") : t("파일을 읽을 수 없습니다."));
            return obj("name", value.getName(), "path", value.getAbsolutePath());
        }
        Node node = resolve(path);
        if (node.directory()) throw new IOException(t("폴더는 대화에 첨부할 수 없습니다."));
        File direct = directDirectory();
        if (direct != null) {
            File local = new File(direct, path).getCanonicalFile();
            if (!local.getPath().startsWith(direct.getCanonicalPath() + File.separator) || !local.isFile())
                throw new IOException(t("파일을 읽을 수 없습니다."));
            return obj("name", node.name, "path", local.getAbsolutePath());
        }
        try (InputStream in = context.getContentResolver().openInputStream(node.uri)) {
            if (in == null) throw new IOException(t("파일을 읽을 수 없습니다."));
            JSONObject stored = attachments.store(in, node.name, node.mime);
            return obj("name", node.name, "path", stored.getString("path"));
        }
    }
    synchronized JSONObject image(String path, ImageStore images) throws Exception {
        if (localSelected()) {
            File value = local(path);
            if (!value.isFile()) throw new IOException(t("이미지 파일을 선택해 주세요."));
            try (InputStream in = new FileInputStream(value)) { return images.store(in, value.getName()); }
        }
        Node n = resolve(path);
        if (n.directory()) throw new IOException(t("이미지 파일을 선택해 주세요."));
        try (InputStream in = context.getContentResolver().openInputStream(n.uri)) {
            if (in == null) throw new IOException(t("이미지 파일을 읽을 수 없습니다."));
            return images.store(in, n.name);
        }
    }
    /** Primary-storage document trees have a documented volume:relative-path ID. */
    public synchronized File directDirectory() {
        if (!workspace().optBoolean("available")) return null;
        if (localSelected()) {
            try { return localRoot(); }
            catch (IOException ignored) { return null; }
        }
        return directTreeDirectory(tree);
    }

    /** Check the persisted grant again without changing the active project or folder preference. */
    synchronized File registeredDirectory(String key) throws IOException {
        ProjectRegistry.Project project = projects.get(key);
        if (project == null || !available(project)) throw new IOException(t("프로젝트가 바뀌었습니다. 다시 열어 주세요."));
        if (isStorage(project)) return storageRoot();
        Uri uri = Uri.parse(project.uri);
        if (!query(documentUri(uri)).directory()) throw new IOException(t("작업 폴더를 열 수 없습니다."));
        File folder = directTreeDirectory(uri);
        if (folder == null) throw new IOException(t("Worktree는 직접 접근 가능한 로컬 폴더만 지원합니다."));
        return folder;
    }

    /** Only registered and currently available project trees get a Linux filesystem path. */
    synchronized Set<File> codexDirectories() {
        Set<File> dirs = new LinkedHashSet<>();
        dirs.add(generalRoot);
        JSONArray entries = projects();
        for (int i = 0; i < entries.length(); i++) {
            JSONArray bindings = entries.optJSONObject(i).optJSONArray("bindings");
            for (int j = 0; j < bindings.length(); j++) {
                JSONObject binding = bindings.optJSONObject(j);
                if (!binding.optBoolean("available")) continue;
                // Engine binds the shared root as cwd only when explicitly selected.
                if (STORAGE_URI.equals(binding.optString("uri"))) continue;
                File dir = directTreeDirectory(Uri.parse(binding.optString("uri")));
                if (dir != null) dirs.add(dir);
            }
        }
        return dirs;
    }

    private static File directTreeDirectory(Uri tree) {
        if (tree == null || !"com.android.externalstorage.documents".equals(tree.getAuthority())) return null;
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int separator = id.indexOf(':');
            if (separator < 0) return null;
            String volume = id.substring(0, separator), relative = id.substring(separator + 1);
            WorkspacePath.segments(relative);
            File root;
            if (volume.equals("primary")) root = Environment.getExternalStorageDirectory().getCanonicalFile();
            else if (volume.equals("home")) root = new File(Environment.getExternalStorageDirectory(), "Documents").getCanonicalFile();
            else if (volume.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) root = new File("/storage", volume).getCanonicalFile();
            else return null;
            File folder = new File(root, relative).getCanonicalFile();
            if (!(folder.equals(root) || folder.getPath().startsWith(root.getPath() + File.separator))) return null;
            return folder.isDirectory() && folder.canRead() ? folder : null;
        } catch (Exception ignored) { return null; }
    }
    private void requireTree() throws IOException {
        requireWorkspaceAvailable();
        if (tree == null) throw new IOException(t("먼저 작업 폴더를 선택해 주세요."));
    }

    private boolean localSelected() { return projects.selected() == null || isStorage(projects.selected()); }
    private File localRoot() throws IOException {
        return isStorage(projects.selected()) ? storageRoot() : safeGeneralRoot();
    }
    private boolean generalAvailable() {
        try { return generalRoot.isDirectory() && generalRoot.canRead() && safeGeneralRoot().isDirectory(); }
        catch (IOException ignored) { return false; }
    }
    private File safeGeneralRoot() throws IOException {
        if (Files.isSymbolicLink(generalRoot.toPath()))
            throw new IOException(t("Codex 작업 폴더는 심볼릭 링크일 수 없습니다."));
        File files = context.getFilesDir().getCanonicalFile(), root = generalRoot.getCanonicalFile();
        if (!root.getPath().startsWith(files.getPath() + File.separator))
            throw new IOException(t("Codex 작업 폴더 경로가 올바르지 않습니다."));
        return root;
    }
    private File local(String path) throws IOException {
        return local(localRoot(), path);
    }
    private File local(File root, String path) throws IOException {
        List<String> segments = WorkspacePath.segments(path);
        File unresolved = root;
        for (String segment : segments) {
            unresolved = new File(unresolved, segment);
            if (Files.isSymbolicLink(unresolved.toPath())) throw new IOException(t("심볼릭 링크는 파일 화면에서 열 수 없습니다."));
        }
        File value = unresolved.getCanonicalFile();
        if (!(value.equals(root) || value.getPath().startsWith(root.getPath() + File.separator)))
            throw new IOException(t("Codex 작업 폴더 안의 경로만 사용할 수 있습니다."));
        return value;
    }
    private JSONObject localJson(File value, String path) throws IOException {
        boolean directory = value.isDirectory();
        String mime = directory ? Document.MIME_TYPE_DIR : Files.probeContentType(value.toPath());
        if (mime == null) mime = "application/octet-stream";
        return obj("name", value.getName(), "path", path, "directory", directory, "mime", mime,
            "size", directory ? 0 : value.length(), "modified", value.lastModified());
    }
    private List<File> localChildren(File parent) throws IOException {
        if (parent.isFile()) throw new InputRejected(t("폴더가 아닙니다."));
        if (!parent.isDirectory()) throw new IOException(t("폴더가 아닙니다."));
        File[] values = parent.listFiles();
        if (values == null) throw new IOException(t("폴더를 열 수 없습니다."));
        if (values.length > 5000) throw new InputRejected(t("한 폴더의 항목이 5,000개를 초과합니다. 더 작은 폴더를 선택해 주세요."));
        ArrayList<File> result = new ArrayList<>(Arrays.asList(values));
        result.sort(Comparator.comparing((File value) -> Files.isSymbolicLink(value.toPath()) || !value.isDirectory())
            .thenComparing(value -> value.getName().toLowerCase(Locale.ROOT)));
        return result;
    }
    private byte[] localBytes(File value, int limit) throws IOException {
        if (!value.isFile()) throw new IOException(value.isDirectory() ? t("폴더는 텍스트로 열 수 없습니다.") : t("파일을 찾을 수 없습니다."));
        if (value.length() > limit) throw new IOException(t("파일 크기 제한을 초과했습니다 (") + (limit / 1024 / 1024) + " MiB).");
        // The file can grow after length() or a provider can report an unknown size.
        return readBounded(Files.newInputStream(value.toPath()), limit);
    }
    private Node query(Uri uri) throws IOException {
        try (Cursor c = context.getContentResolver().query(uri, COLUMNS, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new FileNotFoundException(t("파일을 찾을 수 없습니다."));
            return new Node(uri, c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getInt(5));
        }
    }
    private Node root() throws IOException {
        requireTree();
        return query(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)));
    }
    private List<Node> children(Node parent) throws IOException {
        if (!parent.directory()) throw new InputRejected(t("폴더가 아닙니다."));
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent.id);
        ArrayList<Node> result = new ArrayList<>();
        try (Cursor c = context.getContentResolver().query(children, COLUMNS, null, null, null)) {
            if (c == null) throw new IOException(t("폴더를 열 수 없습니다."));
            while (c.moveToNext()) {
                if (result.size() >= 5000) throw new InputRejected(t("한 폴더의 항목이 5,000개를 초과합니다. 더 작은 폴더를 선택해 주세요."));
                result.add(new Node(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                    c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getInt(5)));
            }
        }
        result.sort(Comparator.comparing((Node n) -> !n.directory()).thenComparing(n -> n.name.toLowerCase(Locale.ROOT)));
        return result;
    }
    private Node resolve(String path) throws IOException {
        Node n = root();
        for (String segment : WorkspacePath.segments(path)) {
            Node found = null;
            for (Node child : children(n)) {
                if (child.name.equals(segment)) {
                    if (found != null) throw new IOException(t("이름이 같은 항목이 여러 개입니다: ") + segment);
                    found = child;
                }
            }
            if (found == null) throw new FileNotFoundException(t("파일을 찾을 수 없습니다: ") + path);
            n = found;
        }
        return n;
    }
    private boolean exists(String path) throws IOException {
        try { resolve(path); return true; } catch (FileNotFoundException e) { return false; }
    }
    public synchronized JSONObject list(String path) throws IOException {
        if (localSelected()) {
            JSONArray entries = new JSONArray();
            File root = localRoot(), parent = local(root, path);
            for (File value : localChildren(parent)) {
                String childPath = path.isEmpty() ? value.getName() : path + "/" + value.getName();
                // Resolve through the canonical boundary before exposing an entry.
                try { entries.put(localJson(local(root, childPath), childPath)); }
                catch (IOException | IllegalArgumentException | SecurityException ignored) { }
            }
            return obj("path", path, "entries", entries);
        }
        JSONArray entries = new JSONArray();
        for (Node n : children(resolve(path))) entries.put(n.json(path.isEmpty() ? n.name : path + "/" + n.name));
        return obj("path", path, "entries", entries);
    }
    public synchronized JSONObject search(String text) throws IOException {
        if (text == null || text.isBlank()) throw new IllegalArgumentException(t("검색어를 입력해 주세요."));
        if (localSelected()) return searchLocal(text);
        String needle = text.toLowerCase(Locale.ROOT);
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add("");
        HashSet<String> seen = new HashSet<>();
        JSONArray results = new JSONArray();
        int visited = 0;
        while (!queue.isEmpty() && visited < 3000 && results.length() < 200) {
            String path = queue.remove();
            Node parent = resolve(path);
            if (!seen.add(parent.id)) continue;
            for (Node n : children(parent)) {
                if (++visited > 3000) break;
                String childPath = path.isEmpty() ? n.name : path + "/" + n.name;
                if (matchesName(needle, n.name, childPath)) results.put(n.json(childPath));
                if (n.directory() && WorkspacePath.segments(childPath).size() < 32) queue.add(childPath);
                if (results.length() >= 200) break;
            }
        }
        return obj("entries", results, "truncated", !queue.isEmpty() || visited >= 3000 || results.length() >= 200);
    }
    private static boolean matchesName(String needle, String name, String path) {
        return (needle.contains("/") ? path : name).toLowerCase(Locale.ROOT).contains(needle);
    }
    private JSONObject searchLocal(String text) throws IOException {
        File root = localRoot();
        boolean skipped = false;
        String needle = text.toLowerCase(Locale.ROOT);
        ArrayDeque<String> queue = new ArrayDeque<>(); queue.add("");
        HashSet<String> seen = new HashSet<>(); JSONArray results = new JSONArray(); int visited = 0;
        while (!queue.isEmpty() && visited < 3000 && results.length() < 200) {
            String path = queue.remove();
            List<File> children;
            try {
                File parent = local(root, path);
                if (!seen.add(parent.getCanonicalPath())) continue;
                children = localChildren(parent);
            } catch (IOException | SecurityException e) {
                if (path.isEmpty()) throw e;
                skipped = true;
                continue;
            }
            for (File child : children) {
                if (++visited > 3000) break;
                String childPath = path.isEmpty() ? child.getName() : path + "/" + child.getName();
                File bounded;
                try { bounded = local(root, childPath); }
                catch (IOException | IllegalArgumentException | SecurityException ignored) { skipped = true; continue; }
                if (matchesName(needle, child.getName(), childPath)) results.put(localJson(bounded, childPath));
                if (bounded.isDirectory() && WorkspacePath.segments(childPath).size() < 32) queue.add(childPath);
                if (results.length() >= 200) break;
            }
        }
        return obj("entries", results, "truncated", skipped || !queue.isEmpty() || visited >= 3000 || results.length() >= 200);
    }
    private byte[] bytes(Node n, int limit) throws IOException {
        if (n.directory()) throw new IOException(t("폴더는 텍스트로 열 수 없습니다."));
        if (n.size > limit) throw new IOException(t("파일 크기 제한을 초과했습니다 (") + (limit / 1024 / 1024) + " MiB).");
        return readBounded(context.getContentResolver().openInputStream(n.uri), limit);
    }
    private static byte[] readBounded(InputStream stream, int limit) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) throw new IOException(t("파일을 읽을 수 없습니다."));
            byte[] buffer = new byte[8192]; int count;
            while ((count = in.read(buffer, 0, Math.min(buffer.length, limit + 1 - out.size()))) != -1) {
                if (out.size() + count > limit) throw new IOException(t("파일 크기 제한을 초과했습니다."));
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }
    static String decode(byte[] data) throws IOException {
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString();
            if (value.indexOf('\0') >= 0) throw new InputRejected(t("텍스트 파일이 아닙니다."));
            return value;
        } catch (CharacterCodingException e) { throw new InputRejected(t("UTF-8 텍스트 파일만 편집할 수 있습니다.")); }
    }
    /** Resolve a clicked link within the existing project grant, never via an external intent. */
    synchronized JSONObject localLink(String value) throws Exception {
        requireWorkspaceAvailable();
        String path = dev.mobilecodex.app.core.LocalFileLink.relative(value,directDirectory());
        boolean directory;
        if (localSelected()) {
            File file=local(path);
            if (!file.isDirectory()&&!file.isFile()) throw new FileNotFoundException(t("파일을 찾을 수 없습니다."));
            directory=file.isDirectory();
        } else {
            File direct=directDirectory();
            if(direct!=null) dev.mobilecodex.app.core.LocalFileLink.checkDirect(direct,path);
            directory=resolve(path).directory();
        }
        if(!directory&&!dev.mobilecodex.app.core.LocalFileLink.viewable(path))
            throw new IOException(t("이 파일 형식은 직접 열 수 없습니다."));
        return obj("path",path,"directory",directory);
    }
    public synchronized JSONObject read(String path) throws IOException {
        byte[] data = readTextBytes(path, TEXT_LIMIT);
        return obj("path", path, "content", decode(data), "sha256", WorkspacePath.hash(data));
    }
    synchronized byte[] readTextBytes(String path, int limit) throws IOException {
        return localSelected() ? localBytes(local(path), limit) : bytes(resolve(path), limit);
    }
    public synchronized Mutation prepare(String operation, JSONObject args) throws Exception {
        if (localSelected()) return prepareLocal(operation, args);
        requireTree();
        String path = args.getString("path");
        WorkspacePath.segments(path);
        if (path.isEmpty()) throw new IOException(t("작업 폴더 자체는 변경할 수 없습니다."));
        Node n = null;
        byte[] before = null;
        String title;
        String preview = path;
        if (operation.equals("mobile_create") || operation.equals("mobile_mkdir")) {
            if (exists(path)) throw new IOException(t("같은 이름의 파일 또는 폴더가 이미 있습니다."));
            if (!resolve(WorkspacePath.parent(path)).directory()) throw new IOException(t("상위 폴더가 없습니다."));
            title = operation.equals("mobile_create") ? t("파일 만들기") : t("폴더 만들기");
        } else {
            n = resolve(path);
            title = switch (operation) {
                case "mobile_write" -> t("파일 수정");
                case "mobile_delete" -> t("파일 삭제");
                case "mobile_rename" -> t("이름 변경");
                case "mobile_move" -> t("파일 이동");
                default -> throw new IOException(t("지원하지 않는 작업입니다."));
            };
        }
        if (operation.equals("mobile_write")) {
            before = bytes(n, TEXT_LIMIT);
            WorkspacePath.requireVersion(args.getString("expectedSha256"), before);
            preview += t("\n\n현재 내용\n") + excerpt(decode(before)) + t("\n\n수정할 내용\n") + excerpt(args.getString("content"));
        }
        if (operation.equals("mobile_create")) preview += "\n\n" + excerpt(args.getString("content"));
        if (operation.equals("mobile_create") || operation.equals("mobile_write")) {
            if (args.getString("content").getBytes(StandardCharsets.UTF_8).length > TEXT_LIMIT)
                throw new IOException(t("텍스트는 최대 1 MiB까지 저장할 수 있습니다."));
        }
        if (operation.equals("mobile_delete")) {
            if (!n.directory() && n.size <= BACKUP_LIMIT) before = bytes(n, BACKUP_LIMIT);
            preview += n.directory() ? t("\n\n폴더와 그 안의 파일을 삭제합니다. 폴더 전체의 복구 사본은 생성하지 않습니다.") :
                before != null ? t("\n\n삭제 전에 앱 안에 복구용 사본을 보관합니다.") : t("\n\n이 큰 파일은 복구 사본 없이 삭제합니다.");
        }
        if (operation.equals("mobile_rename")) {
            String name = args.getString("name"); WorkspacePath.checkName(name);
            String parent = WorkspacePath.parent(path);
            String target = parent.isEmpty() ? name : parent + "/" + name;
            if (exists(target)) throw new IOException(t("같은 이름의 항목이 이미 있습니다."));
            preview += "\n→ " + target;
        }
        if (operation.equals("mobile_move")) {
            String destination = args.getString("destination"); WorkspacePath.segments(destination);
            if (destination.equals(path) || destination.startsWith(path + "/")) throw new IOException(t("자기 안으로 이동할 수 없습니다."));
            if (!resolve(destination).directory()) throw new IOException(t("대상 폴더가 아닙니다."));
            if ((n.flags & Document.FLAG_SUPPORTS_MOVE) == 0) throw new IOException(t("이 저장소는 파일 이동을 지원하지 않습니다."));
            String target = destination.isEmpty() ? n.name : destination + "/" + n.name;
            if (exists(target)) throw new IOException(t("대상 폴더에 같은 이름의 항목이 있습니다."));
            preview += "\n→ " + target;
        }
        return new Mutation(operation, parse(args.toString()), tree.toString(), n == null ? "" : n.id,
            n == null ? 0 : n.modified, before, title, preview, false);
    }
    private String localScope() throws IOException { return "local:" + localRoot().getPath(); }
    private boolean localExists(String path) throws IOException { return local(path).exists(); }
    private void requireMutableLocalPath(String path) throws IOException {
        for (String segment : WorkspacePath.segments(path)) if (segment.equals(".git"))
            throw new IOException(t(".git 내부 파일은 파일 도구로 변경할 수 없습니다."));
    }
    /** Preflight recursive mutations so an ancestor cannot bypass .git or symlink protection. */
    private int requireSafeLocalTreeMutation(File root) throws IOException {
        ArrayDeque<File> pending = new ArrayDeque<>(); pending.add(root);
        int visited = 0;
        while (!pending.isEmpty()) {
            File value = pending.remove();
            if (++visited > 10_000) throw new IOException(t("한 번에 변경할 항목이 10,000개를 초과합니다."));
            if (Files.isSymbolicLink(value.toPath()))
                throw new IOException(t("심볼릭 링크가 포함된 폴더는 파일 도구로 변경할 수 없습니다."));
            if (value.getName().equals(".git"))
                throw new IOException(t(".git 내부 파일은 파일 도구로 변경할 수 없습니다."));
            if (!value.isDirectory()) continue;
            File[] children = value.listFiles();
            if (children == null) throw new IOException(t("폴더를 열 수 없습니다."));
            pending.addAll(Arrays.asList(children));
        }
        return visited;
    }
    private Mutation prepareLocal(String operation, JSONObject args) throws Exception {
        requireWorkspaceAvailable();
        String path = args.getString("path"); requireMutableLocalPath(path);
        if (path.isEmpty()) throw new IOException(t("작업 폴더 자체는 변경할 수 없습니다."));
        File value = local(path); byte[] before = null; String title; String preview = path;
        if (operation.equals("mobile_create") || operation.equals("mobile_mkdir")) {
            if (value.exists()) throw new IOException(t("같은 이름의 파일 또는 폴더가 이미 있습니다."));
            if (!local(WorkspacePath.parent(path)).isDirectory()) throw new IOException(t("상위 폴더가 없습니다."));
            title = operation.equals("mobile_create") ? t("파일 만들기") : t("폴더 만들기");
        } else {
            if (!value.exists()) throw new FileNotFoundException(t("파일을 찾을 수 없습니다: ") + path);
            title = switch (operation) {
                case "mobile_write" -> t("파일 수정");
                case "mobile_delete" -> t("파일 삭제");
                case "mobile_rename" -> t("이름 변경");
                case "mobile_move" -> t("파일 이동");
                default -> throw new IOException(t("지원하지 않는 작업입니다."));
            };
        }
        if (operation.equals("mobile_write")) {
            before = localBytes(value, TEXT_LIMIT);
            WorkspacePath.requireVersion(args.getString("expectedSha256"), before);
            preview += t("\n\n현재 내용\n") + excerpt(decode(before)) + t("\n\n수정할 내용\n") + excerpt(args.getString("content"));
        }
        if (operation.equals("mobile_create")) preview += "\n\n" + excerpt(args.getString("content"));
        if (operation.equals("mobile_create") || operation.equals("mobile_write")) {
            if (args.getString("content").getBytes(StandardCharsets.UTF_8).length > TEXT_LIMIT)
                throw new IOException(t("텍스트는 최대 1 MiB까지 저장할 수 있습니다."));
        }
        boolean recursiveDelete = false;
        if (operation.equals("mobile_delete")) {
            recursiveDelete = requireSafeLocalTreeMutation(value) > 1;
            if (value.isFile() && value.length() <= BACKUP_LIMIT) before = localBytes(value, BACKUP_LIMIT);
            preview += value.isDirectory() ? t("\n\n폴더와 그 안의 파일을 삭제합니다. 폴더 전체의 복구 사본은 생성하지 않습니다.") :
                before != null ? t("\n\n삭제 전에 앱 안에 복구용 사본을 보관합니다.") : t("\n\n이 큰 파일은 복구 사본 없이 삭제합니다.");
        }
        if (operation.equals("mobile_rename")) {
            requireSafeLocalTreeMutation(value);
            String name = args.getString("name"); WorkspacePath.checkName(name);
            String parent = WorkspacePath.parent(path), target = parent.isEmpty() ? name : parent + "/" + name;
            requireMutableLocalPath(target);
            if (localExists(target)) throw new IOException(t("같은 이름의 항목이 이미 있습니다."));
            preview += "\n→ " + target;
        }
        if (operation.equals("mobile_move")) {
            requireSafeLocalTreeMutation(value);
            String destination = args.getString("destination"); WorkspacePath.segments(destination);
            requireMutableLocalPath(destination);
            if (destination.equals(path) || destination.startsWith(path + "/")) throw new IOException(t("자기 안으로 이동할 수 없습니다."));
            if (!local(destination).isDirectory()) throw new IOException(t("대상 폴더가 아닙니다."));
            String target = destination.isEmpty() ? value.getName() : destination + "/" + value.getName();
            if (localExists(target)) throw new IOException(t("대상 폴더에 같은 이름의 항목이 있습니다."));
            preview += "\n→ " + target;
        }
        return new Mutation(operation, parse(args.toString()), localScope(), value.getCanonicalPath(),
            value.exists() ? value.lastModified() : 0, before, title, preview, recursiveDelete);
    }
    private String excerpt(String s) { return s.length() <= 6000 ? s : s.substring(0, 6000) + t("\n… (미리보기 생략)"); }
    public synchronized JSONObject commit(Mutation m) throws Exception {
        if (m.tree.startsWith("local:")) return commitLocal(m);
        requireTree();
        if (!tree.toString().equals(m.tree)) throw new IOException(t("작업 폴더가 변경되어 요청을 취소했습니다."));
        String path = m.args.getString("path");
        // Revalidate after the user has spent time reviewing the confirmation.
        Mutation now = prepare(m.operation, m.args);
        if (!now.documentId.equals(m.documentId) || now.modified != m.modified ||
            (m.before != null && !Arrays.equals(now.before, m.before)))
            throw new IOException(t("확인하는 동안 파일이 변경되었습니다. 다시 시도해 주세요."));
        Node parent = resolve(WorkspacePath.parent(path));
        String recoveryId = "";
        if (m.before != null) recoveryId = backup(m, resolve(path).mime);
        switch (m.operation) {
            case "mobile_create", "mobile_mkdir" -> {
                String mime = m.operation.equals("mobile_mkdir") ? Document.MIME_TYPE_DIR : "text/plain";
                Uri created = DocumentsContract.createDocument(context.getContentResolver(), parent.uri, mime, WorkspacePath.name(path));
                if (created == null) throw new IOException(t("생성하지 못했습니다."));
                if (m.operation.equals("mobile_create")) write(created, m.args.getString("content").getBytes(StandardCharsets.UTF_8));
                path = WorkspacePath.parent(path).isEmpty() ? query(created).name : WorkspacePath.parent(path) + "/" + query(created).name;
            }
            case "mobile_write" -> write(resolve(path).uri, m.args.getString("content").getBytes(StandardCharsets.UTF_8));
            case "mobile_delete" -> {
                if (!DocumentsContract.deleteDocument(context.getContentResolver(), resolve(path).uri)) throw new IOException(t("삭제하지 못했습니다."));
            }
            case "mobile_rename" -> {
                Uri renamed = DocumentsContract.renameDocument(context.getContentResolver(), resolve(path).uri, m.args.getString("name"));
                if (renamed == null) throw new IOException(t("이름을 변경하지 못했습니다."));
                String name = query(renamed).name; WorkspacePath.checkName(name);
                String parentPath = WorkspacePath.parent(path);
                path = parentPath.isEmpty() ? name : parentPath + "/" + name;
            }
            case "mobile_move" -> {
                String destination = m.args.getString("destination");
                Uri moved = DocumentsContract.moveDocument(context.getContentResolver(), resolve(path).uri, parent.uri, resolve(destination).uri);
                if (moved == null) throw new IOException(t("이동하지 못했습니다."));
                String name = query(moved).name; WorkspacePath.checkName(name);
                path = destination.isEmpty() ? name : destination + "/" + name;
            }
            default -> throw new IOException(t("지원하지 않는 작업입니다."));
        }
        if (!recoveryId.isEmpty()) {
            File metadata = new File(backups, recoveryId + ".json");
            JSONObject saved = parse(dev.mobilecodex.app.core.Utf8Files.read(metadata.toPath()));
            if (m.operation.equals("mobile_write")) saved.put("afterSha256", WorkspacePath.hash(bytes(resolve(path), TEXT_LIMIT)));
            else if (m.operation.equals("mobile_delete")) saved.put("afterMissing", true);
            saved.put("completed", true); dev.mobilecodex.app.core.Utf8Files.write(metadata.toPath(), saved.toString());
        }
        return obj("ok", true, "operation", m.operation, "path", path, "recoveryId", recoveryId);
    }
    private JSONObject commitLocal(Mutation m) throws Exception {
        requireWorkspaceAvailable();
        if (!localSelected() || !localScope().equals(m.tree)) throw new IOException(t("작업 폴더가 변경되어 요청을 취소했습니다."));
        Mutation now = prepareLocal(m.operation, m.args);
        if (!now.documentId.equals(m.documentId) || now.modified != m.modified || now.recursiveDelete != m.recursiveDelete ||
                (m.before != null && !Arrays.equals(now.before, m.before)))
            throw new IOException(t("확인하는 동안 파일이 변경되었습니다. 다시 시도해 주세요."));
        String path = m.args.getString("path"); File value = local(path); String recoveryId = "";
        if (m.before != null) recoveryId = backup(m, value.exists() && value.isDirectory() ? Document.MIME_TYPE_DIR :
            Optional.ofNullable(Files.probeContentType(value.toPath())).orElse("application/octet-stream"));
        switch (m.operation) {
            case "mobile_create" -> {
                Files.createFile(value.toPath());
                Files.write(value.toPath(), m.args.getString("content").getBytes(StandardCharsets.UTF_8));
            }
            case "mobile_mkdir" -> Files.createDirectory(value.toPath());
            case "mobile_write" -> Files.write(value.toPath(), m.args.getString("content").getBytes(StandardCharsets.UTF_8));
            case "mobile_delete" -> {
                // An empty folder can receive a file while confirmation is pending.
                // Use non-recursive deletion so the filesystem also checks it is still empty.
                if (m.recursiveDelete) deleteLocal(value);
                else Files.delete(value.toPath());
            }
            case "mobile_rename" -> {
                File target = local(WorkspacePath.parent(path).isEmpty() ? m.args.getString("name") :
                    WorkspacePath.parent(path) + "/" + m.args.getString("name"));
                Files.move(value.toPath(), target.toPath()); path = WorkspacePath.parent(path).isEmpty()
                    ? target.getName() : WorkspacePath.parent(path) + "/" + target.getName();
            }
            case "mobile_move" -> {
                String destination = m.args.getString("destination");
                File target = local(destination.isEmpty() ? value.getName() : destination + "/" + value.getName());
                Files.move(value.toPath(), target.toPath()); path = destination.isEmpty() ? target.getName() : destination + "/" + target.getName();
            }
            default -> throw new IOException(t("지원하지 않는 작업입니다."));
        }
        if ((m.operation.equals("mobile_create") || m.operation.equals("mobile_write")) &&
                !Arrays.equals(localBytes(local(path), TEXT_LIMIT), m.args.getString("content").getBytes(StandardCharsets.UTF_8)))
            throw new IOException(t("저장한 내용을 검증하지 못했습니다. 복구 사본을 확인해 주세요."));
        if (!recoveryId.isEmpty()) {
            File metadata = new File(backups, recoveryId + ".json");
            JSONObject saved = parse(dev.mobilecodex.app.core.Utf8Files.read(metadata.toPath()));
            if (m.operation.equals("mobile_write")) saved.put("afterSha256", WorkspacePath.hash(localBytes(local(path), TEXT_LIMIT)));
            else if (m.operation.equals("mobile_delete")) saved.put("afterMissing", true);
            saved.put("completed", true); dev.mobilecodex.app.core.Utf8Files.write(metadata.toPath(), saved.toString());
        }
        return obj("ok", true, "operation", m.operation, "path", path, "recoveryId", recoveryId);
    }
    private void deleteLocal(File value) throws IOException {
        if (Files.isSymbolicLink(value.toPath())) throw new IOException(t("심볼릭 링크는 삭제할 수 없습니다."));
        if (value.isDirectory()) {
            File[] children = value.listFiles();
            if (children == null) throw new IOException(t("폴더를 열 수 없습니다."));
            for (File child : children) deleteLocal(child);
        }
        Files.delete(value.toPath());
    }
    private void write(Uri uri, byte[] data) throws IOException {
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException(t("파일을 저장할 수 없습니다."));
            out.write(data); out.flush();
        }
        if (!Arrays.equals(bytes(query(uri), TEXT_LIMIT), data)) throw new IOException(t("저장한 내용을 검증하지 못했습니다. 복구 사본을 확인해 주세요."));
    }
    private String backup(Mutation m, String mime) throws Exception {
        String id = UUID.randomUUID().toString();
        if (backups.getUsableSpace() < m.before.length + 10 * 1024 * 1024L) throw new IOException(t("복구 사본을 저장할 공간이 부족합니다."));
        Files.write(new File(backups, id + ".bin").toPath(), m.before);
        JSONObject meta = obj("id", id, "tree", m.tree, "workspace", workspace().optString("name", label), "path", m.args.getString("path"),
            "mime", mime, "operation", m.operation, "timestamp", System.currentTimeMillis(), "sha256", WorkspacePath.hash(m.before));
        Files.write(new File(backups, id + ".json").toPath(), meta.toString().getBytes(StandardCharsets.UTF_8));
        return id;
    }
    public synchronized JSONArray recoveryList() throws Exception {
        JSONArray out = new JSONArray();
        File[] files = backups.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null) return out;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        String scope = localSelected() ? localScope() : tree == null ? "" : tree.toString();
        for (File f : files) {
            JSONObject meta = parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (!scope.isEmpty() && meta.optString("tree").equals(scope)) {
                meta.remove("tree"); out.put(meta);
            }
            if (out.length() >= 100) break;
        }
        return out;
    }
    private JSONObject recoveryMetadata(String id) throws Exception {
        requireWorkspaceAvailable();
        if (!id.matches("[a-f0-9-]{36}")) throw new IOException(t("잘못된 복구 항목입니다."));
        JSONObject meta = parse(dev.mobilecodex.app.core.Utf8Files.read(new File(backups, id + ".json").toPath()));
        String scope = localSelected() ? localScope() : tree == null ? "" : tree.toString();
        if (scope.isEmpty() || !scope.equals(meta.optString("tree"))) throw new IOException(t("다른 프로젝트의 복구 항목입니다."));
        return meta;
    }
    public synchronized JSONObject previewRecovery(String id) throws Exception {
        JSONObject meta = recoveryMetadata(id); byte[] before = Files.readAllBytes(new File(backups, id + ".bin").toPath());
        WorkspacePath.requireVersion(meta.getString("sha256"), before);
        String path = meta.getString("path"), current = "", reason = "", currentHash = "";
        boolean localScope = meta.optString("tree").startsWith("local:");
        boolean present = localScope ? localExists(path) : exists(path), canRestore = meta.optBoolean("completed") && before.length <= TEXT_LIMIT;
        if (present) {
            byte[] after = localScope ? localBytes(local(path), TEXT_LIMIT) : bytes(resolve(path), TEXT_LIMIT);
            current = decode(after); currentHash = WorkspacePath.hash(after);
            if (!WorkspacePath.hash(after).equals(meta.optString("afterSha256"))) { canRestore = false; reason = t("파일이 이후에 변경되었습니다. 사본을 다른 위치에 저장해서 비교해 주세요."); }
        } else if (!meta.optBoolean("afterMissing")) { canRestore = false; reason = t("현재 파일이 없습니다. 사본을 다른 위치에 저장해 주세요."); }
        if (!meta.optBoolean("completed")) reason = t("이전 버전 또는 완료 상태를 확인할 수 없는 사본입니다. 다른 위치에 저장할 수 있습니다.");
        return obj("id", id, "path", path, "before", before.length <= TEXT_LIMIT ? decode(before) : t("[1 MiB보다 큰 사본 · 다른 위치에 저장해 확인하세요]"), "after", current, "currentSha256", currentHash, "beforeExists", true, "afterExists", present,
            "canRestore", canRestore, "actionLabel", t("이 사본으로 복원"), "note", reason.isEmpty() ? t("수정·삭제 직전 사본입니다. 복원 전에 현재 파일을 다시 확인합니다.") : reason);
    }
    public synchronized JSONObject recoveryMutation(String id) throws Exception {
        JSONObject preview = previewRecovery(id);
        if (!preview.getBoolean("canRestore")) throw new IOException(preview.optString("note", t("이 사본을 자동 복원할 수 없습니다.")));
        String path = preview.getString("path");
        if (preview.getBoolean("afterExists")) return obj("operation", "mobile_write", "arguments", obj("path", path, "content", preview.getString("before"), "expectedSha256", preview.getString("currentSha256")));
        return obj("operation", "mobile_create", "arguments", obj("path", path, "content", preview.getString("before")));
    }
    /** Exports a backup to a fresh user-picked destination; never overwrites the source. */
    public synchronized void exportRecovery(String id, Uri destination) throws Exception {
        if (!id.matches("[a-f0-9-]{36}")) throw new IOException(t("잘못된 복구 항목입니다."));
        byte[] data = Files.readAllBytes(new File(backups, id + ".bin").toPath());
        JSONObject meta = parse(dev.mobilecodex.app.core.Utf8Files.read(new File(backups, id + ".json").toPath()));
        WorkspacePath.requireVersion(meta.getString("sha256"), data);
        try (OutputStream out = context.getContentResolver().openOutputStream(destination, "wt")) {
            if (out == null) throw new IOException(t("복구 사본을 내보낼 수 없습니다."));
            out.write(data);
        }
    }
    public static final class Mutation {
        public final String operation, tree, documentId, title, preview;
        public final JSONObject args;
        public final long modified;
        public final byte[] before;
        private final boolean recursiveDelete;
        Mutation(String operation, JSONObject args, String tree, String documentId, long modified, byte[] before, String title, String preview, boolean recursiveDelete) {
            this.recursiveDelete = recursiveDelete;
            this.operation = operation; this.args = args; this.tree = tree; this.documentId = documentId;
            this.modified = modified; this.before = before; this.title = title; this.preview = preview;
        }
    }
    private static final class Node {
        final Uri uri;
        final String id, name, mime;
        final long size, modified;
        final int flags;
        Node(Uri uri, String id, String name, String mime, long size, long modified, int flags) {
            this.uri = uri; this.id = id; this.name = name; this.mime = mime; this.size = size; this.modified = modified; this.flags = flags;
        }
        boolean directory() { return Document.MIME_TYPE_DIR.equals(mime); }
        JSONObject json(String path) { return obj("name", name, "path", path, "directory", directory(), "mime", mime, "size", size, "modified", modified); }
    }
}
