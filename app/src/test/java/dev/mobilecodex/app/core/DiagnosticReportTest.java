package dev.mobilecodex.app.core;
import org.json.JSONObject;
import org.junit.Test;
import static dev.mobilecodex.app.core.Json.obj;
import static org.junit.Assert.*;
public class DiagnosticReportTest {
    @Test public void reportsActualVersionsAndOnlyFixedErrorCategories() {
        for (String version : new String[]{"0.3.7", "0.3.8", "1.20.300"})
            assertEquals(version, DiagnosticReport.build(obj("errorCode", "usage_limit"),version,35,"arm64","other","phone","unknown","unknown").optString("appVersion"));
        JSONObject invalid = DiagnosticReport.build(obj("errorCode", "secret"),"private-version",35,"arm64","other","phone","unknown","unknown");
        assertEquals("unknown", invalid.optString("appVersion")); assertEquals("operation_failed", invalid.optString("errorCode"));
    }
    @Test public void detailedStagesRemainCompatibleWithDeployedRelayVocabulary() {
        for (String stage : new String[]{"runtime_check", "config_prepare", "environment_prepare", "service_start"})
            assertEquals("before_spawn", report(obj("stage", stage)).optString("stage"));
        for (String stage : new String[]{"account_read", "limits_read", "conversation_restore"})
            assertEquals("initialized", report(obj("stage", stage)).optString("stage"));
        assertEquals("ready", report(obj("stage", "login_rpc")).optString("stage"));
        for (String stage : new String[]{"runtime_prepare", "login_prepare"})
            assertEquals("unknown", report(obj("stage", stage)).optString("stage"));
        assertEquals("unknown", report(obj("stage", "secret /private/path")).optString("stage"));
    }
    @Test public void schemaFourPreservesKnownNonLoginStagesAndRejectsArbitraryValues() {
        for (String stage : new String[]{"runtime_prepare", "runtime_check", "config_prepare", "environment_prepare", "service_start", "account_read", "limits_read", "conversation_restore"}) {
            JSONObject value = report(obj("operation", "other", "stage", stage, "message", "private-token"));
            assertEquals(4, value.optInt("schema")); assertEquals(stage, value.optString("stage")); assertEquals(27, value.length());
            assertFalse(value.toString().contains("private-token"));
        }
        for (String stage : new String[]{"chat_turn", "chat_queue", "chat_history", "chat_metadata"}) {
            JSONObject value = report(obj("operation", "chat", "stage", stage, "_scope","private-id"));
            assertEquals(4, value.optInt("schema")); assertEquals(stage, value.optString("stage")); assertFalse(value.toString().contains("private-id"));
            assertEquals("unknown", report(obj("operation", "other", "stage", stage)).optString("stage"));
        }
        assertEquals(2, report(obj("operation","chat","stage","private-token")).optInt("schema"));
        assertEquals("unknown", report(obj("operation","chat","stage","files_action")).optString("stage"));
        assertEquals(3, report(obj("operation","login","stage","account_read","failureKind","unknown")).optInt("schema"));
    }
    @Test public void copiesOnlyFixedFieldsAndCoarseDeviceBuckets() {
        JSONObject source = obj("errorCode", "initialize_timeout", "stage", "initialize_sent", "operation", "login", "stdoutBytes", 12,
            "token", "secret", "message", "private chat", "path", "/private/account", "stderrCategory", "private log", "spawnMs", -1);
        JSONObject report = DiagnosticReport.build(source, "0.3.6", 35, "arm64", "private device model", "tablet", "le8gb", "16k");
        String encoded = report.toString();
        assertFalse(encoded.contains("secret")); assertFalse(encoded.contains("private")); assertFalse(encoded.contains("/"));
        assertEquals(27, report.length()); assertEquals("other", report.optString("manufacturer"));
        assertEquals("none", report.optString("stderrCategory")); assertEquals(-1, report.optLong("spawnMs"));
        assertTrue(report.optString("reportId").matches("[a-f0-9-]{36}"));
        assertNotEquals(report.optString("reportId"), DiagnosticReport.build(source, "0.3.6",35,"arm64","other","phone","unknown","unknown").optString("reportId"));
    }
    @Test public void countersAreBoundedAndTimingsRounded() {
        JSONObject report = DiagnosticReport.build(obj("stdoutBytes",Long.MAX_VALUE,"invalidJson",-10,"elapsedMs",602001,"firstByteMs",155),"0.3.6",35,"arm64","google","phone","unknown","4k");
        assertEquals(100000000,report.optLong("stdoutBytes")); assertEquals(0,report.optLong("invalidJson"));
        assertEquals(600000,report.optLong("elapsedMs")); assertEquals(100,report.optLong("firstByteMs"));
    }
    @Test public void recordsTransportCountsWithoutCapturingContent() throws Exception {
        StartupDiagnostics stats = new StartupDiagnostics(); stats.spawned(); stats.initializing(); stats.written();
        stats.bytes(8); stats.line(); stats.invalid(); stats.unmatched(); stats.stderr(5);
        JSONObject snapshot = stats.snapshot("initialize_timeout","pending",true,-1,"none");
        assertEquals(8,snapshot.optLong("stdoutBytes")); assertEquals(1,snapshot.optLong("stdoutLines"));
        assertEquals(1,snapshot.optLong("invalidJson")); assertEquals(1,snapshot.optLong("unmatchedIds")); assertEquals(5,snapshot.optLong("stderrBytes"));
        assertEquals(-1,snapshot.optLong("responseMs")); assertEquals("initialize_sent",snapshot.optString("stage"));
        assertFalse(snapshot.has("message")); assertFalse(snapshot.has("stdout"));
    }
    @Test public void missingMeasurementsAreNotMeasuredZeros() throws Exception {
        JSONObject absent = report(obj()), zero = report(new StartupDiagnostics().snapshot("start_failure", "active", false, 0, "none"));
        assertEquals(2, absent.getInt("schema"));
        for (String key : new String[]{"elapsedMs", "stdoutBytes", "stdoutLines", "stderrBytes", "invalidJson", "unmatchedIds", "processAlive"}) {
            assertTrue(key, absent.has(key) && absent.isNull(key));
            assertFalse(key, zero.isNull(key));
        }
        assertEquals(0, zero.getLong("stdoutBytes")); assertFalse(zero.getBoolean("processAlive"));
        assertEquals(-1, absent.getLong("spawnMs")); assertEquals(-1, absent.getInt("exitCode"));
    }
    @Test public void measuredReportMatchesSharedRelayAndPreviewFixture() throws Exception {
        assertFixture("/diagnostic-v2.json", report(obj("operation", "login")));
        Object operation = new Object();
        var failure = DiagnosticFailure.login(null, operation, "login_result", "active", null);
        JSONObject measured = DiagnosticFailure.snapshot(failure, operation).put("operation", "login");
        assertFixture("/diagnostic-login-v3.json", DiagnosticReport.build(measured, "0.4.0", 35, "arm64", "other", "phone", "unknown", "unknown"));
    }
    @Test public void unrecognizedLoginValuesAreUnknownAndExtraFieldsNeverReachThePreview() {
        JSONObject value = report(obj("operation", "login", "stage", "/private/path", "failureKind", "private-value",
            "token", "secret", "email", "private@example.test", "account", "private-account",
            "loginId", "private-id", "message", "private-chat", "stderr", "private-log"));
        assertEquals("unknown", value.optString("stage"));
        assertEquals("unknown", value.optString("failureKind"));
        assertFalse(value.toString().contains("private"));
        assertFalse(value.toString().contains("secret"));
        assertEquals(28, value.length());
    }
    private void assertFixture(String path, JSONObject actual) throws Exception {
        try (var input = getClass().getResourceAsStream(path)) {
            assertNotNull(input);
            JSONObject fixture = new JSONObject(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            actual.put("reportId", fixture.getString("reportId"));
            assertEquals(fixture.length(), actual.length());
            for (var keys = fixture.keys(); keys.hasNext();) {
                String key = keys.next();
                Object expected = fixture.get(key), observed = actual.get(key);
                if (expected instanceof Number) {
                    assertTrue(key, observed instanceof Number);
                    assertEquals(key, expected.toString(), observed.toString());
                } else assertEquals(key, expected, observed);
            }
        }
    }
    private static JSONObject report(JSONObject source) {
        return DiagnosticReport.build(source, "0.3.6", 35, "arm64", "other", "phone", "unknown", "unknown");
    }
}
