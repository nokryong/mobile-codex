package dev.mobilecodex.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import dev.mobilecodex.app.core.DiagnosticFailure;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

public class ChatLibraryTest {
    private static JSONObject message(int i, String text) {
        return obj("id", "m" + i, "role", "assistant", "text", text, "agentName", "Ada");
    }
    private static JSONObject chat(String id, JSONArray messages) {
        return obj("id", id, "title", "Local " + id, "workspaceKey", id, "messages", messages);
    }

    @Test public void staleHistoryIsAnInputRefusalButDuplicateIdsRemainReportable() throws Exception {
        JSONObject row = message(1, "local");
        JSONArray rows = array(row);
        Object operation = new Object();
        var stale = assertThrows(DiagnosticFailure.InputRejected.class, () -> ChatLibrary.locate(rows, "missing"));
        assertNull(DiagnosticFailure.actionSnapshot(stale, operation));
        var absent = assertThrows(DiagnosticFailure.InputRejected.class, () -> ChatLibrary.visible(array(), "missing"));
        assertNull(DiagnosticFailure.actionSnapshot(absent, operation));
        assertEquals(0, ChatLibrary.locate(rows, "m1"));
        var duplicate = assertThrows(IOException.class, () -> ChatLibrary.locate(array(row, row), "m1"));
        assertFalse(duplicate instanceof DiagnosticFailure.InputRejected);
        assertEquals("io_failure", DiagnosticFailure.actionSnapshot(duplicate, operation).getString("errorCode"));
        JSONObject selected = chat("a", rows).put("savedMessages", obj("m1", "old"));
        var staleNote = assertThrows(DiagnosticFailure.InputRejected.class,
            () -> ChatLibrary.saveMessage(selected, "m1", true, "new", "outdated"));
        assertNull(DiagnosticFailure.actionSnapshot(staleNote, operation));
        assertEquals("old", selected.getJSONObject("savedMessages").getString("m1"));
    }

    @Test public void metadataStagingKeepsLiveRepliesButNeverMutatesExistingFieldsBeforeCommit() throws Exception {
        JSONObject reply = message(1, "stream");
        JSONObject selected = chat("a", array(reply)).put("savedMessages", obj("m1", "before"));
        JSONObject unrelated = chat("b", array(message(2, "other")));
        JSONArray sessions = array(selected, unrelated);
        ChatLibrary.Edit edit = ChatLibrary.stageMetadata(sessions, selected);
        edit.chat().put("title", "new title").put("pinned", true);
        ChatLibrary.saveMessage(edit.chat(), "m1", true, "after", "before");
        assertEquals("Local a", selected.getString("title"));
        assertFalse(selected.has("pinned"));
        assertEquals("before", selected.getJSONObject("savedMessages").getString("m1"));
        assertSame(unrelated, edit.sessions().getJSONObject(1));
        assertSame(edit.chat(), edit.sessions().getJSONObject(0));
        assertEquals("after", edit.chat().getJSONObject("savedMessages").getString("m1"));
        reply.put("text", "stream complete");
        assertEquals("stream complete", edit.chat().getJSONArray("messages").getJSONObject(0).getString("text"));
        assertThrows(IOException.class, () -> ChatLibrary.stageMetadata(sessions, edit.chat()));
    }

    @Test public void searchesLiteralMessagesTitlesAndBoundProjectsWithoutLeakingHiddenFields() throws Exception {
        JSONObject note = message(1, "한글.".repeat(45) + "[TEST] (.*) 확인");
        note.put("prompt", "invisible prompt");
        JSONObject normal = chat("a", array(note));
        JSONObject other = chat("b", array(message(1, "[test]")));
        JSONObject deleted = chat("deleted", array(note)).put("deletionPending", true);
        JSONObject archive = chat("archive", array(note)).put("archived", true);
        JSONArray sessions = array(normal, other, deleted, archive);
        JSONArray hits = ChatLibrary.search(sessions, obj("query", "[test]", "workspaceKeys", array("a", "c"))).getJSONArray("hits");
        assertEquals(1, hits.length());
        assertEquals("m1", hits.getJSONObject(0).getString("messageId"));
        assertTrue(hits.getJSONObject(0).getString("snippet").contains("[TEST]"));
        assertFalse(hits.toString().contains("invisible"));
        assertEquals(0, ChatLibrary.search(sessions, obj("query", "invisible")).getJSONArray("hits").length());
        assertEquals(1, ChatLibrary.search(sessions, obj("mode", "archive", "query", "(.*)")).getJSONArray("hits").length());
        assertEquals(2, ChatLibrary.search(sessions, obj("query", "local")).getJSONArray("hits").length());
        assertEquals(1, ChatLibrary.search(sessions, obj("threadId", "a", "query", "한글")).getJSONArray("hits").length());
        assertEquals(0, ChatLibrary.search(sessions, obj("workspaceKeys", array(), "query", "local")).getJSONArray("hits").length());
        assertThrows(IOException.class, () -> ChatLibrary.visible(sessions, "deleted"));
        assertThrows(IOException.class, () -> ChatLibrary.search(sessions, obj("query", "x".repeat(161))));
    }

    @Test public void pagesDoNotSkipTitlesOrRepeatMessagesWhenNewRepliesArrive() throws Exception {
        JSONArray messages = new JSONArray();
        for (int i = 0; i < 89; i++) messages.put(message(i, "Local " + i));
        JSONArray chats = array(chat("other", array()), chat("project", messages));
        Set<String> seen = new HashSet<>();
        JSONObject args = obj("query", "local");
        for (int page = 0; page < 6; page++) {
            JSONObject result = ChatLibrary.search(chats, args);
            JSONArray hits = result.getJSONArray("hits");
            assertTrue(hits.length() <= 30);
            for (int i = 0; i < hits.length(); i++) {
                JSONObject hit = hits.getJSONObject(i);
                assertTrue(seen.add(hit.getString("threadId") + "/" + hit.getString("messageId")));
            }
            if (!result.has("cursor")) break;
            args.put("cursor", result.getJSONObject("cursor"));
            messages.put(message(100 + page, "Local added later"));
        }
        assertEquals(91, seen.size());
        assertTrue(seen.contains("other/"));
        assertTrue(seen.contains("project/m0"));
        assertThrows(IOException.class, () -> ChatLibrary.search(array(), args));
    }

    @Test public void budgetAllowsPagingPastLongNonMatchingRuns() throws Exception {
        JSONArray rows = array(message(0, "target"), message(1, "a".repeat(1_000_000)));
        JSONArray chats = array(chat("id", rows));
        JSONObject first = ChatLibrary.search(chats, obj("query", "target"));
        assertEquals(0, first.getJSONArray("hits").length());
        JSONObject next = ChatLibrary.search(chats, obj("query", "target", "cursor", first.get("cursor")));
        assertEquals("m0", next.getJSONArray("hits").getJSONObject(0).getString("messageId"));
    }

    @Test public void bookmarksSearchPrivateNotesAndRejectStaleEditsAndAmbiguousIds() throws Exception {
        JSONObject chat = chat("a", array(message(1, "body"), message(2, "other")));
        ChatLibrary.saveMessage(chat, "m1", true, "  회의 결정  ", null);
        ChatLibrary.saveMessage(chat, "m1", true, "", null);
        JSONObject args = obj("query", "결정", "mode", "saved");
        JSONObject hit = ChatLibrary.search(array(chat), args).getJSONArray("hits").getJSONObject(0);
        assertEquals("회의 결정", hit.getString("note"));
        assertEquals("body", hit.getString("snippet"));
        assertThrows(IOException.class, () -> ChatLibrary.saveMessage(chat, "m1", true, "oops", "old"));
        assertThrows(IOException.class, () -> ChatLibrary.saveMessage(chat, "m1", true, "x".repeat(501), "회의 결정"));
        ChatLibrary.saveMessage(chat, "m1", false, "", "회의 결정");
        assertFalse(chat.has("savedMessages"));
        assertThrows(IOException.class, () -> ChatLibrary.saveMessage(chat, "m1", true, "stale", ""));
        chat.getJSONArray("messages").put(message(1, "duplicate"));
        assertThrows(IOException.class, () -> ChatLibrary.saveMessage(chat, "m1", true, "", null));
    }

    @Test public void followUpsArePrivateMarkersOnSavedMessagesAndDoNotLoseTheNoteWhenDone() throws Exception {
        JSONObject chat = chat("a", array(message(1, "reply"), message(2, "other")));
        JSONArray sessions = array(chat);
        assertThrows(IOException.class, () -> ChatLibrary.followUp(chat, "m1", true));
        ChatLibrary.saveMessage(chat, "m1", true, "test before shipping", null);
        ChatLibrary.saveMessage(chat, "m2", true, "another", null);
        ChatLibrary.followUp(chat, "m1", true);
        ChatLibrary.followUp(chat, "m1", true);
        assertEquals(1, ChatLibrary.pendingCount(chat));
        JSONObject args = obj("mode", "pending", "query", "shipping");
        assertEquals("m1", ChatLibrary.search(sessions, args).getJSONArray("hits").getJSONObject(0).getString("messageId"));
        assertEquals(0, ChatLibrary.search(sessions, obj("mode","pending","workspaceKeys",array("b"))).getJSONArray("hits").length());
        ChatLibrary.Edit edit = ChatLibrary.stageMetadata(sessions, chat);
        ChatLibrary.followUp(edit.chat(), "m1", false);
        assertEquals(1, ChatLibrary.pendingCount(chat));
        assertEquals(0, ChatLibrary.pendingCount(edit.chat()));
        assertEquals("test before shipping", edit.chat().getJSONObject("savedMessages").getString("m1"));
        assertEquals(0, ChatLibrary.search(edit.sessions(), args).getJSONArray("hits").length());
        ChatLibrary.saveMessage(chat, "m1", false, "", "test before shipping");
        assertFalse(chat.has("followUps"));
        assertEquals(0, ChatLibrary.pendingCount(chat));
    }

    @Test public void transcriptIsImmutableContainsEntireHistoryAndOmitsHiddenFields() throws Exception {
        JSONArray rows = new JSONArray();
        for (int i = 0; i < 89; i++) rows.put(message(i, "문장 " + i));
        JSONObject row = message(89, "~~~\n```\n![image](https://example.org/1)");
        row.put("createdAt", 1000L).put("attachments", array(obj("name", "/private/photo.png", "id", "secret")))
            .put("images", array(obj("url", "secret"))).put("nativeSession", "secret").put("prompt", "secret");
        rows.put(row);
        JSONObject session = chat("a", rows).put("savedMessages", obj("m1", "secret"));
        ChatTranscript export = new ChatTranscript(session);
        row.put("text", "modified later");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        export.writeTo(output);
        String md = output.toString(StandardCharsets.UTF_8);
        assertTrue(md.contains("문장 0\n") && md.contains("문장 88\n"));
        assertTrue(md.contains("## Ada · 1970-01-01T00:00:01Z"));
        assertTrue(md.contains("````text\n~~~\n```\n![image]"));
        assertTrue(md.contains("photo.png"));
        assertFalse(md.contains("secret") || md.contains("private") || md.contains("modified later"));
        assertThrows(IOException.class, () -> export.writeTo(null));
    }
}
