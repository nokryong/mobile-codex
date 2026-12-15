package dev.mobilecodex.app;

import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import static dev.mobilecodex.app.core.Json.obj;

/** Aggregate only recorded invocations. No account IDs, messages, prices or inferred token totals. */
final class ActivitySummary {
    static final int MAX_PER_CHAT = 200;
    private static final Set<String> PROVIDERS = Set.of("codex","claude","gemini","local");
    private ActivitySummary() {}

    private static final class Totals {
        int calls, completed, failed, interrupted, timed;
        long workMs;
        void add(JSONObject row) {
            calls++;
            switch (row.optString("status")) {
                case "completed" -> completed++;
                case "failed" -> failed++;
                case "interrupted" -> interrupted++;
            }
            long ms = row.optLong("workMs", -1);
            if (ms >= 0 && ms <= Long.MAX_VALUE - workMs) { timed++; workMs += ms; }
        }
        JSONObject view() {
            return obj("calls", calls, "completed", completed, "failed", failed, "interrupted", interrupted,
                "timed", timed, "workMs", workMs);
        }
    }

    private static final class Window {
        final long from, to;
        final Totals all = new Totals();
        final Map<String, Totals> providers = new LinkedHashMap<>();
        Window(long from, long to) { this.from = from; this.to = to; }
        void add(JSONObject row) {
            long started = row.optLong("startedAt");
            if (started < from || started > to) return;
            all.add(row);
            String id = row.optString("agent");
            providers.computeIfAbsent(PROVIDERS.contains(id) ? id : "other", key -> new Totals()).add(row);
        }
        JSONObject view() {
            Map<String, JSONObject> agents = new LinkedHashMap<>();
            providers.forEach((key, value) -> agents.put(key, value.view()));
            return obj("from", from, "to", to, "total", all.view(), "agents", new JSONObject(agents));
        }
    }

    static JSONObject summarize(JSONArray sessions, boolean week, Clock clock) {
        ZonedDateTime now = ZonedDateTime.now(clock);
        long to = now.toInstant().toEpochMilli();
        Window current, previous;
        if (week) {
            long span = Duration.ofDays(7).toMillis();
            current = new Window(to - span + 1, to);
            previous = new Window(to - 2 * span + 1, to - span);
        } else {
            ZonedDateTime start = now.toLocalDate().withDayOfMonth(1).atStartOfDay(clock.getZone());
            ZonedDateTime prior = start.minusMonths(1);
            long from = start.toInstant().toEpochMilli();
            // The comparison includes the same local time of day, except when last month ended earlier.
            long cutoff = now.getDayOfMonth() > prior.toLocalDate().lengthOfMonth()
                ? from - 1 : now.minusMonths(1).toInstant().toEpochMilli();
            current = new Window(from, to);
            previous = new Window(prior.toInstant().toEpochMilli(), cutoff);
        }
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject chat = sessions.optJSONObject(i);
            if (chat == null || chat.optBoolean("deletionPending")) continue;
            JSONArray rows = chat.optJSONArray("invocations");
            if (rows == null) continue;
            for (int j = Math.max(0, rows.length() - MAX_PER_CHAT); j < rows.length(); j++) {
                JSONObject row = rows.optJSONObject(j);
                if (row == null) continue;
                current.add(row); previous.add(row);
            }
        }
        return obj("current", current.view(), "previous", previous.view());
    }
}
