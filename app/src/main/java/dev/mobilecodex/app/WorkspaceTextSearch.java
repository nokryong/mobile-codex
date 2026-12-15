package dev.mobilecodex.app;

import dev.mobilecodex.app.core.LocalFileLink;
import dev.mobilecodex.app.core.WorkspacePath;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import static dev.mobilecodex.app.core.Json.obj;
import static dev.mobilecodex.app.core.Texts.t;

/** Explicit, read-only search. Yield between small batches on the engine's workspace queue. */
final class WorkspaceTextSearch {
    static final int FILE_LIMIT = 256 * 1024, BYTE_LIMIT = 12 * 1024 * 1024;
    static final int RESULT_LIMIT = 100, ENTRY_LIMIT = 3000;
    private static final Set<String> IGNORED = Set.of(".git", ".hg", ".svn", ".gradle", ".cache",
        ".ssh", ".aws", ".gnupg", ".venv", "node_modules", "__pycache__", "build", "dist", "target");
    private static final Set<String> PRIVATE = Set.of("credentials.json", "secrets.json", "auth.json",
        "service-account.json", "local.properties", "keystore.properties");
    private final Pattern pattern;
    private final ArrayDeque<String> folders = new ArrayDeque<>(), files = new ArrayDeque<>();
    private final JSONArray hits = new JSONArray();
    private final long started = System.nanoTime();
    final String requestId;
    private int visited, scanned, bytes, skipped;
    private boolean limited;

    WorkspaceTextSearch(String requestId, String query) throws IOException {
        if (requestId.isBlank() || requestId.length() > 80 || query.isBlank() || query.length() > 160
                || query.indexOf('\n') >= 0 || query.indexOf('\r') >= 0)
            throw new IOException(t("검색어는 한 줄로 160자까지 입력해 주세요."));
        this.requestId = requestId;
        pattern = Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        folders.add("");
    }

    /** Returns null when another batch is needed. Project identity is checked by the caller each time. */
    JSONObject step(DocumentStore documents) throws Exception {
        long stop = System.nanoTime() + 40_000_000L;
        for (int batch = 0; batch < 8 && (!files.isEmpty() || !folders.isEmpty()); batch++) {
            if (hits.length() >= RESULT_LIMIT || bytes >= BYTE_LIMIT || System.nanoTime() - started > 45_000_000_000L) {
                limited = true;
                break;
            }
            if (!files.isEmpty()) {
                String path = files.remove();
                int allowance = Math.min(FILE_LIMIT, BYTE_LIMIT - bytes);
                byte[] raw;
                try {
                    raw = documents.readTextBytes(path, allowance);
                } catch (IOException | SecurityException unavailable) {
                    // An interrupted provider stream may already have used its whole allowance.
                    bytes += allowance;
                    skipped++;
                    if (allowance < FILE_LIMIT) limited = true;
                    if (System.nanoTime() >= stop) break;
                    continue;
                }
                bytes += raw.length;
                try {
                    String text = DocumentStore.decode(raw);
                    scanned++;
                    scan(path, text, raw);
                } catch (IOException notText) { skipped++; }
            } else {
                String folder = folders.remove();
                try { enqueue(documents.list(folder).getJSONArray("entries")); }
                catch (IOException | SecurityException unavailable) {
                    if (folder.isEmpty()) throw unavailable;
                    skipped++;
                }
            }
            if (System.nanoTime() >= stop) break;
        }
        if (!limited && (!files.isEmpty() || !folders.isEmpty())) return null;
        return obj("entries", hits, "scanned", scanned, "skipped", skipped,
            "truncated", limited || visited >= ENTRY_LIMIT || hits.length() >= RESULT_LIMIT);
    }

    private void enqueue(JSONArray entries) throws IOException {
        for (int i = 0; i < entries.length(); i++) {
            if (++visited > ENTRY_LIMIT) { folders.clear(); break; }
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String name = entry.optString("name").toLowerCase(Locale.ROOT), path = entry.optString("path");
            if (entry.optBoolean("directory")) {
                if (IGNORED.contains(name) || WorkspacePath.segments(path).size() >= 32) skipped++;
                else folders.add(path);
            } else if (entry.optLong("size") > FILE_LIMIT || name.startsWith(".env") || PRIVATE.contains(name)
                    || !LocalFileLink.textViewable(path)) skipped++;
            else files.add(path);
        }
    }

    // One hit per matching line. Match offsets and snippet boundaries are UTF-16, as in the WebView.
    private void scan(String path, String text, byte[] raw) {
        Matcher match = pattern.matcher(text);
        String hash = null;
        int line = 1, start = 0;
        while (start < text.length() && match.find(start)) {
            if (hash == null) hash = WorkspacePath.hash(raw);
            for (int i = start; i < match.start(); i++) {
                char c = text.charAt(i);
                if (c == '\n' || c == '\r') {
                    if (c == '\r' && text.charAt(i + 1) == '\n') i++;
                    start = i + 1;
                    line++;
                }
            }
            int end = match.end();
            while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') end++;
            int from = Math.max(start, match.start() - 56), to = Math.min(end, match.end() + 80);
            if (from > start && Character.isLowSurrogate(text.charAt(from))) from--;
            if (to < end && Character.isLowSurrogate(text.charAt(to))) to++;
            String prefix = from > start ? "…" : "";
            hits.put(obj("path", path, "line", line, "sha256", hash, "column", match.start() - start,
                "snippet", prefix + text.substring(from, to) + (to < end ? "…" : ""),
                "offset", prefix.length() + match.start() - from, "length", match.end() - match.start()));
            if (hits.length() >= RESULT_LIMIT || end == text.length()) break;
            start = end + 1;
            if (text.charAt(end) == '\r' && start < text.length() && text.charAt(start) == '\n') start++;
            line++;
        }
    }
}
