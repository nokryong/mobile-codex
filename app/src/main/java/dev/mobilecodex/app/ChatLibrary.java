package dev.mobilecodex.app;

import java.io.IOException;
import dev.mobilecodex.app.core.DiagnosticFailure;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import static dev.mobilecodex.app.core.Json.obj;
import static dev.mobilecodex.app.core.Texts.t;

/** Local display history only. Never query provider sessions, attachments, prompts or tool traces. */
final class ChatLibrary {
    private ChatLibrary() {}
    static final int PAGE_SIZE = 30;
    static final int MAX_NOTE = 500;
    private static final int SCAN_ROWS = 1500, SCAN_CHARS = 1_000_000;

    static JSONObject visible(JSONArray sessions, String id) throws IOException {
        if (!id.isBlank()) for (int i = sessions.length() - 1; i >= 0; i--) {
            JSONObject chat = sessions.optJSONObject(i);
            if (chat != null && !chat.optBoolean("deletionPending") && id.equals(chat.optString("id"))) return chat;
        }
        throw new DiagnosticFailure.InputRejected(t("대화를 찾을 수 없습니다."));
    }

    // Metadata edits run on the engine queue. Stage only the selected chat and bookmark map.
    // The messages (including live replies) and all unrelated chats remain untouched.
    record Edit(JSONArray sessions, JSONObject chat) {}

    static Edit stageMetadata(JSONArray sessions, JSONObject source) throws Exception {
        JSONArray next = new JSONArray();
        JSONObject copy = copyFields(source);
        JSONObject saved = source.optJSONObject("savedMessages");
        if (saved != null) copy.put("savedMessages", copyFields(saved));
        JSONObject pending = source.optJSONObject("followUps");
        if (pending != null) copy.put("followUps", copyFields(pending));
        boolean found = false;
        for (int i = 0; i < sessions.length(); i++) {
            Object item = sessions.opt(i);
            if (item == source) { next.put(copy); found = true; }
            else next.put(item);
        }
        if (!found) throw new IOException(t("이전 메시지 위치가 오래되었습니다. 대화를 다시 열어 주세요."));
        return new Edit(next, copy);
    }

    private static JSONObject copyFields(JSONObject source) throws Exception {
        JSONObject copy = new JSONObject();
        for (Iterator<String> keys = source.keys(); keys.hasNext();) {
            String key = keys.next();
            copy.put(key, source.get(key));
        }
        return copy;
    }

    static int locate(JSONArray messages, String messageId) throws IOException {
        int found = -1;
        if (messages != null && !messageId.isBlank()) for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m != null && messageId.equals(m.optString("id"))) {
                // Duplicate stored IDs are an invariant violation, not an expected stale UI request.
                if (found >= 0) throw new IOException(t("이전 메시지 위치가 오래되었습니다. 대화를 다시 열어 주세요."));
                found = i;
            }
        }
        if (found < 0) throw stale();
        return found;
    }

    private static IOException stale() {
        return new DiagnosticFailure.InputRejected(t("이전 메시지 위치가 오래되었습니다. 대화를 다시 열어 주세요."));
    }

    static String speaker(JSONObject session, JSONObject message) {
        if ("user".equals(message.optString("role"))) return t("사용자");
        if ("quotaDelegation".equals(message.optString("kind"))) return t("자동 위임");
        if ("proConsultation".equals(message.optString("kind")) || "ChatGPT Pro".equals(message.optString("source"))) return "ChatGPT Pro";
        String name = message.optString("agentName");
        if (name.isBlank()) name = message.optString("agent");
        if (name.isBlank() || "codex".equals(name)) name = session.optString("codexName", "Codex");
        return name.isBlank() ? "Codex" : name;
    }

    static void saveMessage(JSONObject chat, String messageId, boolean save, String note, String expected) throws Exception {
        JSONArray messages = chat.optJSONArray("messages");
        JSONObject message = messages.getJSONObject(locate(messages, messageId));
        if (message.optString("text").isBlank()) throw stale();
        JSONObject saved = chat.optJSONObject("savedMessages");
        if (saved == null) saved = new JSONObject();
        if (expected != null && (!saved.has(messageId) || !expected.equals(saved.optString(messageId)))) {
            throw new DiagnosticFailure.InputRejected(t("저장한 메모가 바뀌었습니다. 다시 열어 주세요."));
        }
        if (save) {
            if (note.length() > MAX_NOTE) throw new DiagnosticFailure.InputRejected(t("메모는 500자까지 입력할 수 있습니다."));
            if (expected != null || !saved.has(messageId)) saved.put(messageId, note.trim());
        } else {
            saved.remove(messageId);
            clearFollowUp(chat, messageId);
        }
        if (saved.length() == 0) chat.remove("savedMessages");
        else chat.put("savedMessages", saved);
    }

    private static void clearFollowUp(JSONObject chat, String id) {
        JSONObject pending = chat.optJSONObject("followUps");
        if (pending == null) return;
        pending.remove(id);
        if (pending.length() == 0) chat.remove("followUps");
    }

    static void followUp(JSONObject chat, String id, boolean enabled) throws Exception {
        JSONObject saved = chat.optJSONObject("savedMessages");
        if (saved == null || !saved.has(id) || chat.optBoolean("archived")) throw stale();
        locate(chat.optJSONArray("messages"), id);
        if (!enabled) { clearFollowUp(chat, id); return; }
        JSONObject pending = chat.optJSONObject("followUps");
        if (pending == null) pending = new JSONObject();
        chat.put("followUps", pending.put(id, true));
    }

    static int pendingCount(JSONObject chat) {
        JSONObject pending = chat.optJSONObject("followUps");
        return pending == null || chat.optBoolean("archived") ? 0 : pending.length();
    }

    /** The cursor uses a local chat id and chronological message index. Appending new replies
     * cannot shift an older page. Cap work per request so a Stop or approval can run between pages. */
    static JSONObject search(JSONArray sessions, JSONObject args) throws IOException {
        String query = args.optString("query").trim(), mode = args.optString("mode", "all");
        if (query.length() > 160 || !Set.of("all", "saved", "pending", "archive").contains(mode)) throw stale();
        boolean onlySaved = mode.equals("saved") || mode.equals("pending");
        String thread = args.optString("threadId");
        JSONArray workspaceKeys = args.optJSONArray("workspaceKeys");
        Pattern pattern = query.isEmpty() ? null : Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        JSONObject cursor = args.optJSONObject("cursor");
        JSONArray hits = new JSONArray();
        int rows = 0, chars = 0;
        for (int s = sessions.length() - 1; s >= 0; s--) {
            JSONObject chat = sessions.optJSONObject(s);
            if (chat == null || chat.optBoolean("deletionPending") || chat.optString("id").isBlank()) continue;
            String id = chat.optString("id");
            if (cursor != null && !id.equals(cursor.optString("threadId"))) continue;
            if (chat.optBoolean("archived") != mode.equals("archive") || (!thread.isEmpty() && !id.equals(thread))
                    || !workspaceMatches(workspaceKeys, chat.optString("workspaceKey"))) continue;
            JSONObject saved = chat.optJSONObject("savedMessages");
            if (onlySaved && (saved == null || saved.length() == 0)) continue;
            JSONObject pending = chat.optJSONObject("followUps");
            if (mode.equals("pending") && (pending == null || pending.length() == 0)) continue;
            String title = chat.optString("title");
            if ("음성 대화".equals(title)) title = t(title);
            JSONArray messages = chat.optJSONArray("messages");
            int size = messages == null ? 0 : messages.length();
            int position = cursor == null ? -1 : cursor.optInt("index", -2);
            if (position < -1 || position >= size && position != -1) throw stale();
            cursor = null;
            // -1 represents the title. Saved and To do always list individual messages.
            if (position == -1) {
                if (!onlySaved && (pattern == null || pattern.matcher(title).find())) {
                    if (hits.length() >= PAGE_SIZE) return page(hits, id, -1);
                    hits.put(obj("threadId", id, "messageId", ""));
                }
                if (pattern == null && !onlySaved) continue;
                position = size - 1;
            }
            for (int i = position; i >= 0; i--) {
                if (hits.length() >= PAGE_SIZE || rows >= SCAN_ROWS || chars >= SCAN_CHARS) return page(hits, id, i);
                rows++;
                JSONObject message = messages.optJSONObject(i);
                if (message == null) continue;
                String mid = message.optString("id");
                if (mid.isBlank()) continue;
                boolean marked = saved != null && saved.has(mid);
                if (onlySaved && !marked) continue;
                boolean open = marked && pending != null && pending.optBoolean(mid);
                if (mode.equals("pending") && !open) continue;
                String text = message.optString("text"), note = marked ? saved.optString(mid) : "";
                chars += text.length();
                Matcher match = pattern == null ? null : pattern.matcher(text);
                int at = 0;
                if (match != null) {
                    if (match.find()) at = match.start();
                    else if (!marked || !pattern.matcher(note).find()) continue;
                }
                hits.put(obj("threadId", id, "messageId", mid, "speaker", speaker(chat, message),
                    "snippet", excerpt(text, at, query.length()), "createdAt", message.optLong("createdAt"),
                    "saved", marked, "note", note, "pending", open));
            }
        }
        if (cursor != null) throw stale();
        return obj("hits", hits);
    }

    private static JSONObject page(JSONArray hits, String id, int index) {
        return obj("hits", hits, "cursor", obj("threadId", id, "index", index));
    }

    private static boolean workspaceMatches(JSONArray keys, String key) {
        if (keys == null) return true;
        for (int i = 0; i < keys.length(); i++) if (key.equals(keys.opt(i))) return true;
        return false;
    }

    private static String excerpt(String text, int at, int matchLength) {
        int start = Math.max(0, at - 48), end = Math.min(text.length(), start + Math.max(180, matchLength + 72));
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) start--;
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end++;
        return (start > 0 ? "…" : "") + text.substring(start, end) + (end < text.length() ? "…" : "");
    }
}
