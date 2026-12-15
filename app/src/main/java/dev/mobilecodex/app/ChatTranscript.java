package dev.mobilecodex.app;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import static dev.mobilecodex.app.core.Texts.t;

/** Snapshot display strings on the engine queue. A document provider may take time to write. */
final class ChatTranscript {
    private record Entry(String heading, String body, List<String> files) {}
    private final String title;
    private final List<Entry> entries = new ArrayList<>();

    ChatTranscript(JSONObject chat) {
        title = label(chat.optString("title", t("대화")));
        JSONArray messages = chat.optJSONArray("messages");
        for (int i = 0; messages != null && i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null) continue;
            String heading = label(ChatLibrary.speaker(chat, message));
            long createdAt = message.optLong("createdAt");
            if (createdAt > 0) heading += " · " + Instant.ofEpochMilli(createdAt);
            String status = message.optString("status");
            if (!status.isBlank() && !status.equals("completed") && !status.equals("complete")) heading += " · " + label(status);
            List<String> files = new ArrayList<>();
            collectFiles(files, message.optJSONArray("attachments"), t("첨부 파일"));
            collectFiles(files, message.optJSONArray("images"), t("이미지"));
            entries.add(new Entry(heading, message.optString("text"), files));
        }
    }

    private static void collectFiles(List<String> files, JSONArray items, String fallback) {
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject file = items.optJSONObject(i);
            String name = file == null ? "" : file.optString("name");
            int sep = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
            name = name.substring(sep + 1);
            files.add(label(name.isBlank() ? fallback : name));
        }
    }

    private static String label(String value) {
        return value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim()
            .replaceAll("([\\\\`*_<>\\[\\]#!|&~])", "\\\\$1");
    }

    void writeTo(OutputStream stream) throws IOException {
        if (stream == null) throw new IOException(t("대화를 파일로 저장하지 못했습니다."));
        Writer out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
        out.write("# " + title + "\n\n");
        for (Entry entry : entries) {
            out.write("## " + entry.heading + "\n\n");
            // Literal fenced text keeps arbitrary HTML and remote image references inert.
            if (!entry.body.isEmpty()) {
                int run = 0, longest = 2;
                for (int i = 0; i < entry.body.length(); i++) {
                    run = entry.body.charAt(i) == '`' ? run + 1 : 0;
                    longest = Math.max(longest, run);
                }
                String fence = "`".repeat(longest + 1);
                out.write(fence + "text\n");
                out.write(entry.body);
                if (!entry.body.endsWith("\n")) out.write('\n');
                out.write(fence + "\n\n");
            }
            for (String file : entry.files) out.write("- " + file + "\n");
            if (!entry.files.isEmpty()) out.write('\n');
        }
        out.flush();
    }
}
