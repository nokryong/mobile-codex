package dev.mobilecodex.app;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

public class ActivitySummaryTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2024-03-31T03:45:00Z"), ZoneId.of("Asia/Seoul"));
    private static JSONObject row(String agent, String at, String status) {
        return obj("agent",agent,"startedAt",Instant.parse(at).toEpochMilli(),"status",status,"accountKey","private");
    }
    @Test public void shorterMonthIncludesAllLeapDayAndNeverReadsMessageBodiesOrRemovedChats() throws Exception {
        JSONObject first = row("codex","2024-02-29T15:00:00Z","completed").put("workMs",100);
        JSONObject chat = obj("archived",true,"messages",array(obj("text","private")),"invocations",array(
            row("claude","2024-02-29T14:59:59.999Z","failed"), first,
            row("codex","2024-03-31T03:45:00Z","interrupted").put("workMs",200),
            row("codex","2024-03-31T03:45:00.001Z","completed")));
        JSONObject result = ActivitySummary.summarize(array(chat,obj("deletionPending",true,"invocations",array(first))),false,CLOCK);
        JSONObject current = result.getJSONObject("current"), previous = result.getJSONObject("previous");
        assertEquals(1,previous.getJSONObject("total").getInt("failed"));
        assertEquals(current.getLong("from")-1, previous.getLong("to"));
        JSONObject totals=current.getJSONObject("total");
        assertEquals(2,totals.getInt("calls")); assertEquals(300,totals.getLong("workMs"));
        assertEquals(2,current.getJSONObject("agents").getJSONObject("codex").getInt("timed"));
        assertEquals(1,totals.getInt("interrupted")); assertEquals(1,totals.getInt("completed"));
        assertFalse(result.toString().contains("private"));
    }
    @Test public void monthlyComparisonEndsAtTheSameLocalTimeAndKeepsMissingDurationsDistinct() throws Exception {
        Clock clock=Clock.fixed(Instant.parse("2026-12-16T01:02:03Z"),ZoneId.of("Asia/Seoul"));
        JSONArray rows=array(row("codex","2026-11-16T01:02:03Z","completed"),
            row("codex","2026-11-16T01:02:04Z","completed"),
            row("private","2026-12-16T01:01:01Z","running"));
        JSONObject result=ActivitySummary.summarize(array(obj("invocations",rows)),false,clock);
        assertEquals(1,result.getJSONObject("previous").getJSONObject("total").getInt("calls"));
        assertEquals(0,result.getJSONObject("current").getJSONObject("total").getInt("timed"));
        assertEquals(1,result.getJSONObject("current").getJSONObject("agents").getJSONObject("other").getInt("calls"));
        assertFalse(result.toString().contains("private"));
    }
    @Test public void eachConversationHasItsOwnLimitEvenWhenAStoredHistoryIsLonger() throws Exception {
        JSONArray longHistory = new JSONArray();
        longHistory.put(row("claude","2024-03-29T03:45:00Z","failed"));
        for (int i = 0; i < 200; i++) longHistory.put(row("codex","2024-03-30T03:45:00Z","completed"));
        JSONObject current = ActivitySummary.summarize(array(obj("invocations", longHistory),
            obj("invocations", array(row("local","2024-03-30T03:45:00Z","failed")))), true, CLOCK).getJSONObject("current");
        assertEquals(201, current.getJSONObject("total").getInt("calls"));
        assertEquals(1, current.getJSONObject("total").getInt("failed"));
        assertFalse(current.getJSONObject("agents").has("claude"));
    }
    @Test public void sevenDayIntervalsDoNotDoubleCountBoundaryOrIncludeTheFuture() throws Exception {
        JSONArray rows=array(row("codex","2024-03-24T03:45:00Z","completed"),
            row("gemini","2024-03-24T03:45:00.001Z","completed"),
            row("claude","2024-03-17T03:45:00Z","failed"),row("local","2024-04-01T00:00:00Z","completed"));
        JSONObject result=ActivitySummary.summarize(array(obj("invocations",rows)),true,CLOCK);
        for (String period : new String[]{"current","previous"})
            assertEquals(1,result.getJSONObject(period).getJSONObject("total").getInt("calls"));
    }
}
