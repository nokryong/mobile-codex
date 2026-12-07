package dev.mobilecodex.app.core;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import static dev.mobilecodex.app.core.Json.*;
import static org.junit.Assert.*;

public class DelegationMailboxTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private long now = 1_700_000_000_000L;
    private DelegationMailbox mailbox() throws Exception {
        DelegationMailbox box = new DelegationMailbox(new File(temporary.getRoot(), "delegation"), () -> now);
        box.prepare(); return box;
    }
    private Path inbox(String name, String content) throws Exception {
        Path file = temporary.getRoot().toPath().resolve("delegation/inbox/" + name);
        Files.createDirectories(file.getParent());
        return Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }
    private static String readUtf8(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
    private static void writeUtf8(Path path, String value) throws Exception {
        Files.write(path, value.getBytes(StandardCharsets.UTF_8));
    }
    private String request(String id, String prompt) { return obj("version", 1, "id", id, "createdAtMs", now, "prompt", prompt).toString(); }
    private Path work(String id) { return temporary.getRoot().toPath().resolve("delegation/work/" + id + ".json"); }
    private Path result(String id) { return temporary.getRoot().toPath().resolve("delegation/results/" + id + ".json"); }
    private String rejectCode(DelegationMailbox box, Path file) throws Exception {
        try { box.claim(file); fail("Expected rejection"); return ""; }
        catch (DelegationMailbox.Rejected rejected) { return rejected.code; }
    }

    @Test public void validRequestIsClaimedIntoWorkBeforeParsing() throws Exception {
        DelegationMailbox box = mailbox();
        Path file = inbox(ID + ".json", request(ID, "안녕 Codex"));
        assertEquals(List.of(file), box.pending());
        DelegationMailbox.Request request = box.claim(file);
        assertEquals(ID, request.id()); assertEquals("안녕 Codex", request.prompt()); assertEquals(now, request.createdAtMs());
        assertFalse(Files.exists(file)); assertTrue(Files.exists(work(ID)));
        assertNull("No receipt until the engine publishes one", box.result(ID));
    }
    @Test public void signedRequestsCarryStrictFlagsAndBoundedProofs() throws Exception {
        DelegationMailbox box = mailbox();
        JSONObject signed = obj("version", 2, "id", ID, "prompt", "Open Settings",
                "fullPhoneControl", "true", "proof", "AQID");
        assertEquals("invalid_phone_control_flag", rejectCode(box, inbox(ID + ".json", signed.toString())));
        Files.delete(result(ID));
        signed.put("fullPhoneControl", false).put("proof", "?");
        assertEquals("invalid_proof", rejectCode(box, inbox(ID + ".json", signed.toString())));
        Files.delete(result(ID));
        signed.put("proof", "AQID");
        DelegationMailbox.Request request = box.claim(inbox(ID + ".json", signed.toString()));
        assertArrayEquals(new byte[]{1, 2, 3}, request.signedMode().proof());
        assertEquals(now, request.createdAtMs());
    }

    @Test public void signedPhoneControlRequestIsRejectedAndConsumed() throws Exception {
        DelegationMailbox box = mailbox();
        JSONObject signed = obj("version", 2, "id", ID, "prompt", "Open Settings",
                "fullPhoneControl", true, "proof", "AQID");
        assertEquals("phone_control_unavailable", rejectCode(box, inbox(ID + ".json", signed.toString())));
        JSONObject receipt = box.result(ID);
        assertEquals("rejected", receipt.getString("status"));
        assertEquals("phone_control_unavailable", receipt.getString("code"));
        assertFalse(Files.exists(work(ID)));
        // The id is spent: a downgraded resubmission under the same id never reaches dispatch.
        signed.put("fullPhoneControl", false);
        assertEquals("duplicate", rejectCode(box, inbox(ID + ".json", signed.toString())));
        assertEquals("phone_control_unavailable", box.result(ID).getString("code"));
    }

    @Test public void publishesOnlyTheActiveChallengeAndItsHandsetDeadline() throws Exception {
        DelegationMailbox box = mailbox();
        byte[] nonce = new byte[32];
        var challenge = new dev.mobilecodex.app.core.hostproof.HostTaskAuthorization.Challenge("phone", nonce, now + 30_000);
        nonce[0] = 1;
        box.publishChallenge(challenge);
        Path file = box.root().toPath().resolve("challenge.json");
        JSONObject view = new JSONObject(readUtf8(file));
        assertEquals(3, view.length());
        assertEquals("phone", view.getString("enrollmentId"));
        assertArrayEquals(new byte[32], java.util.Base64.getDecoder().decode(view.getString("challenge")));
        assertEquals(now + 30_000, view.getLong("expiryMs"));
        box.clearChallenge();
        assertFalse(Files.exists(file));
    }

    @Test public void stagingDotFilesAreNeverListedAndPendingIsBounded() throws Exception {
        DelegationMailbox box = mailbox();
        inbox("." + ID + ".json.tmp", "{partial");
        for (int i = 0; i < DelegationMailbox.MAX_SCAN + 3; i++) inbox(String.format("%032x", i) + ".json", "{}");
        List<Path> pending = box.pending();
        assertEquals(DelegationMailbox.MAX_SCAN, pending.size());
        assertTrue(pending.stream().noneMatch(p -> p.getFileName().toString().startsWith(".")));
        assertEquals(String.format("%032x", 0) + ".json", pending.get(0).getFileName().toString());
    }
    @Test public void invalidFileNameIsDeletedAndReceiptedWithoutUsingTheName() throws Exception {
        DelegationMailbox box = mailbox();
        Path file = inbox("..%2Fescape.json", request(ID, "x"));
        assertEquals("invalid_filename", rejectCode(box, file));
        assertFalse(Files.exists(file));
        try (var entries = Files.list(temporary.getRoot().toPath().resolve("delegation/results"))) {
            List<Path> receipts = entries.toList();
            assertEquals(1, receipts.size());
            assertTrue(receipts.get(0).getFileName().toString().matches("invalid-[0-9a-f]{16}\\.json"));
            JSONObject receipt = new JSONObject(readUtf8(receipts.get(0)));
            assertEquals("rejected", receipt.getString("status")); assertEquals("invalid_filename", receipt.getString("code"));
            assertFalse(receipt.toString().contains("escape"));
        }
        Path upper = inbox(ID.toUpperCase() + ".json", request(ID, "x"));
        assertEquals("invalid_filename", rejectCode(box, upper));
    }
    @Test public void duplicateIdNeverReclaimsAndKeepsTheFirstReceipt() throws Exception {
        DelegationMailbox box = mailbox();
        box.claim(inbox(ID + ".json", request(ID, "first")));
        JSONObject running = box.receipt(ID, "running", "", ""); DelegationMailbox.set(running, "turnId", "turn-1");
        box.publish(running);
        Path again = inbox(ID + ".json", request(ID, "second"));
        assertEquals("duplicate", rejectCode(box, again));
        assertFalse(Files.exists(again));
        assertEquals("turn-1", box.result(ID).getString("turnId"));
        // A claimed-but-unreceipted id is equally final.
        String other = ID.replace('0', 'f');
        Files.createDirectories(work(other).getParent()); writeUtf8(work(other), request(other, "claimed"));
        assertEquals("duplicate", rejectCode(box, inbox(other + ".json", request(other, "replay"))));
        assertEquals("claimed", new JSONObject(readUtf8(work(other))).getString("prompt"));
    }
    @Test public void malformedRequestsAreRejectedWithConcreteCodesAndReleaseWork() throws Exception {
        DelegationMailbox box = mailbox();
        String[][] cases = {
            {"invalid_json", "{\"version\":1,\"id\":\"" + ID + "\",\"createdAtMs\":" + now + ",\"prompt\":\"x\",}"},
            {"invalid_json", "{\"version\":1,\"version\":1,\"id\":\"" + ID + "\",\"createdAtMs\":" + now + ",\"prompt\":\"x\"}"},
            {"invalid_json", "[1]"},
            {"unexpected_field", obj("version", 1, "id", ID, "createdAtMs", now, "prompt", "x", "model", "gpt").toString()},
            {"missing_field", obj("version", 1, "id", ID, "createdAtMs", now).toString()},
            {"unsupported_version", obj("version", 3, "id", ID, "createdAtMs", now, "prompt", "x").toString()},
            {"unsupported_version", obj("version", "1", "id", ID, "createdAtMs", now, "prompt", "x").toString()},
            {"id_mismatch", obj("version", 1, "id", ID.replace('0', '1'), "createdAtMs", now, "prompt", "x").toString()},
            {"invalid_timestamp", obj("version", 1, "id", ID, "createdAtMs", "now", "prompt", "x").toString()},
            {"invalid_timestamp", obj("version", 1, "id", ID, "createdAtMs", 1.5, "prompt", "x").toString()},
            {"stale", obj("version", 1, "id", ID, "createdAtMs", now - DelegationMailbox.MAX_AGE_MS - 1, "prompt", "x").toString()},
            {"future_timestamp", obj("version", 1, "id", ID, "createdAtMs", now + DelegationMailbox.MAX_FUTURE_MS + 1, "prompt", "x").toString()},
            {"invalid_prompt", obj("version", 1, "id", ID, "createdAtMs", now, "prompt", 7).toString()},
            {"prompt_empty", obj("version", 1, "id", ID, "createdAtMs", now, "prompt", " \n").toString()},
            {"prompt_too_long", obj("version", 1, "id", ID, "createdAtMs", now, "prompt", "가".repeat(DelegationMailbox.MAX_PROMPT_BYTES / 3 + 1)).toString()},
        };
        for (String[] test : cases) {
            Files.deleteIfExists(result(ID));
            assertEquals(test[1], test[0], rejectCode(box, inbox(ID + ".json", test[1])));
            assertFalse(test[0], Files.exists(work(ID)));
            JSONObject receipt = box.result(ID);
            assertEquals("rejected", receipt.getString("status")); assertEquals(test[0], receipt.getString("code"));
            assertFalse("Receipts never echo the prompt", receipt.toString().contains("\"prompt\""));
        }
        assertEquals(DelegationMailbox.MAX_PROMPT_BYTES / 3 * 3, "가".repeat(DelegationMailbox.MAX_PROMPT_BYTES / 3).getBytes(StandardCharsets.UTF_8).length);
        Files.deleteIfExists(result(ID));
        assertEquals("가".repeat(DelegationMailbox.MAX_PROMPT_BYTES / 3), box.claim(inbox(ID + ".json", request(ID, "가".repeat(DelegationMailbox.MAX_PROMPT_BYTES / 3)))).prompt());
    }
    @Test public void oversizedAndNonUtf8FilesAreRejected() throws Exception {
        DelegationMailbox box = mailbox();
        assertEquals("file_too_large", rejectCode(box, inbox(ID + ".json", "{\"pad\":\"" + "a".repeat(DelegationMailbox.MAX_FILE_BYTES) + "\"}")));
        Files.deleteIfExists(result(ID));
        Path binary = temporary.getRoot().toPath().resolve("delegation/inbox/" + ID + ".json");
        Files.write(binary, new byte[]{'{', (byte) 0xC3, (byte) 0x28, '}'});
        assertEquals("invalid_utf8", rejectCode(box, binary));
    }
    @Test public void boundaryTimestampsAreAccepted() throws Exception {
        DelegationMailbox box = mailbox();
        String oldest = ID.replace('0', '2'), newest = ID.replace('0', '3');
        assertEquals(now - DelegationMailbox.MAX_AGE_MS, box.claim(inbox(oldest + ".json", obj("version", 1, "id", oldest, "createdAtMs", now - DelegationMailbox.MAX_AGE_MS, "prompt", "x").toString())).createdAtMs());
        assertEquals(now + DelegationMailbox.MAX_FUTURE_MS, box.claim(inbox(newest + ".json", obj("version", 1, "id", newest, "createdAtMs", now + DelegationMailbox.MAX_FUTURE_MS, "prompt", "x").toString())).createdAtMs());
    }
    @Test public void terminalReceiptReleasesWorkAndRunningReceiptKeepsIt() throws Exception {
        DelegationMailbox box = mailbox();
        box.claim(inbox(ID + ".json", request(ID, "x")));
        JSONObject running = box.receipt(ID, "running", "", ""); box.publish(running);
        assertTrue(Files.exists(work(ID))); assertEquals("running", box.result(ID).getString("status"));
        now += 5;
        JSONObject done = box.receipt(ID, "completed", "", ""); DelegationMailbox.set(done, "turnId", "turn-9"); box.publish(done);
        assertFalse(Files.exists(work(ID)));
        JSONObject receipt = box.result(ID);
        assertEquals("completed", receipt.getString("status")); assertEquals("turn-9", receipt.getString("turnId")); assertEquals(1, receipt.getInt("version"));
        assertEquals(now, receipt.getLong("updatedAtMs"));
        try (var entries = Files.list(result(ID).getParent())) { assertTrue("No temp files linger", entries.allMatch(p -> p.getFileName().toString().endsWith(".json"))); }
    }
    @Test public void restartReconciliationMarksClaimedWorkUncertainWithoutTouchingTerminalReceipts() throws Exception {
        DelegationMailbox box = mailbox();
        String finished = ID.replace('0', '4'), unreceipted = ID.replace('0', '5'), running = ID.replace('0', '6');
        for (String id : new String[]{finished, unreceipted, running}) { Files.createDirectories(work(id).getParent()); writeUtf8(work(id), request(id, "p")); }
        box.publish(box.receipt(finished, "completed", "", ""));
        writeUtf8(work(finished), request(finished, "p"));
        JSONObject live = box.receipt(running, "running", "", ""); DelegationMailbox.set(live, "turnId", "turn-2"); box.publish(live);
        writeUtf8(work(running).resolveSibling("junk.txt"), "ignored");
        assertEquals(2, new DelegationMailbox(new File(temporary.getRoot(), "delegation"), () -> now).reconcile("process_restarted"));
        assertEquals("completed", box.result(finished).getString("status"));
        assertEquals("uncertain", box.result(unreceipted).getString("status")); assertEquals("process_restarted", box.result(unreceipted).getString("code"));
        assertEquals("uncertain", box.result(running).getString("status")); assertEquals("turn-2", box.result(running).getString("turnId"));
        try (var entries = Files.list(work(ID).getParent())) { assertEquals(0, entries.count()); }
        assertEquals("duplicate", rejectCode(box, inbox(unreceipted + ".json", request(unreceipted, "replay"))));
    }
    @Test public void reasonsAreBoundedSingleLineAndReceiptIdsAreValidated() throws Exception {
        DelegationMailbox box = mailbox();
        String reason = DelegationMailbox.bounded("line one\nline two\t" + "x".repeat(400));
        assertEquals(DelegationMailbox.MAX_REASON_CHARS, reason.length()); assertFalse(reason.contains("\n"));
        assertEquals("", DelegationMailbox.bounded(null));
        try { box.publish(obj("id", "../escape", "status", "completed")); fail(); } catch (java.io.IOException expected) { }
        assertNull(box.result("not-an-id"));
    }
}
