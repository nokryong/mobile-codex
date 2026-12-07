package dev.mobilecodex.app.core;

import dev.mobilecodex.app.core.sync.StrictJson;
import dev.mobilecodex.app.core.hostproof.HostTaskAuthorization.Challenge;
import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import static dev.mobilecodex.app.core.Json.*;

/**
 * Debug-only, app-private task mailbox for an authorized ADB controller (reached through
 * {@code run-as}). Plain files only: no socket, listener, exported component or permission.
 *
 * <p>Layout under {@code filesDir/delegation}:
 * <ul>
 *   <li>{@code inbox/<id>.json} — published by the host with a same-directory atomic rename.
 *       Names starting with {@code .} are host staging files and are ignored.</li>
 *   <li>{@code work/<id>.json} — claimed before dispatch. A claimed file that survives a
 *       process restart is reported as {@code uncertain}; it is never replayed.</li>
 *   <li>{@code results/<id>.json} — the receipt: {@code running} while the turn is in flight,
 *       then exactly one terminal status. A receipt or work file for an id is the dedup ledger.</li>
 * </ul>
 * Receipts carry app-generated codes and bounded reasons only; never the prompt or model output.
 */
public final class DelegationMailbox {
    public static final int VERSION = 1;
    public static final int MAX_FILE_BYTES = 16 * 1024;
    public static final int MAX_PROMPT_BYTES = 4096;
    public static final long MAX_AGE_MS = 5 * 60_000L, MAX_FUTURE_MS = 60_000L;
    public static final int MAX_REASON_CHARS = 200;
    /** Bounded work per scan; the rest waits for the next scan. */
    public static final int MAX_SCAN = 16;
    private static final Pattern ID = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern INBOX_NAME = Pattern.compile("[0-9a-f]{32}\\.json");
    private static final Set<String> FIELDS = Set.of("version", "id", "createdAtMs", "prompt");

    private static final Set<String> SIGNED_FIELDS = Set.of("version", "id", "prompt", "fullPhoneControl", "proof");
    private static final int MAX_PROOF_BYTES = 1024;
    private static final int MAX_PROOF_TEXT = 4 * ((MAX_PROOF_BYTES + 2) / 3);

    /** A signed paired-host task. Its {@code fullPhoneControl} field is always {@code false}. */
    public record SignedMode(byte[] proof) {
        public SignedMode { proof = proof.clone(); }
        @Override public byte[] proof() { return proof.clone(); }
    }

    public record Request(String id, long createdAtMs, String prompt, SignedMode signedMode) {}
    /** A request that did not start a turn. The receipt is already written when visible. */
    public static final class Rejected extends Exception {
        public final String code;
        public Rejected(String code, String reason) { super(reason); this.code = code; }
    }

    private final Path root, inbox, work, results;
    private final LongSupplier clock;

    public DelegationMailbox(File root) { this(root, System::currentTimeMillis); }
    DelegationMailbox(File root, LongSupplier clock) {
        this.root = root.toPath(); inbox = this.root.resolve("inbox"); work = this.root.resolve("work"); results = this.root.resolve("results");
        this.clock = clock;
    }
    public File root() { return root.toFile(); }
    public void prepare() throws IOException { Files.createDirectories(inbox); Files.createDirectories(work); Files.createDirectories(results); }

    /** Inbox candidates in name order. Host staging files (dot-prefixed) are never touched. */
    public List<Path> pending() throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> entries = Files.list(inbox)) {
            entries.filter(p -> !p.getFileName().toString().startsWith(".")).sorted().limit(MAX_SCAN).forEach(out::add);
        } catch (NoSuchFileException missing) { prepare(); }
        return out;
    }

    /** Previously claimed work from an earlier process never finished observably. Record the ambiguity; do not replay. */
    public int reconcile(String code) throws IOException {
        int marked = 0;
        List<Path> claimed = new ArrayList<>();
        try (Stream<Path> entries = Files.list(work)) { entries.forEach(claimed::add); }
        catch (NoSuchFileException missing) { prepare(); return 0; }
        for (Path file : claimed) {
            String name = file.getFileName().toString();
            String id = name.endsWith(".json") ? name.substring(0, name.length() - 5) : "";
            if (ID.matcher(id).matches()) {
                JSONObject existing = result(id);
                if (existing == null || !terminal(existing.optString("status"))) {
                    JSONObject receipt = existing == null ? receipt(id, "uncertain", code, "") : existing;
                    set(receipt, "status", "uncertain"); set(receipt, "code", code); set(receipt, "reason", ""); set(receipt, "updatedAtMs", clock.getAsLong());
                    write(id, receipt); marked++;
                }
            }
            Files.deleteIfExists(file);
        }
        return marked;
    }
    private static boolean terminal(String status) { return Set.of("completed", "failed", "interrupted", "uncertain", "rejected").contains(status); }

    /**
     * Move one inbox file into {@code work} before anything reads it, then validate the claimed bytes.
     * Invalid input or an already known id never reaches dispatch.
     */
    public Request claim(Path file) throws IOException, Rejected {
        String name = file.getFileName().toString();
        if (!INBOX_NAME.matcher(name).matches() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(file);
            // The untrusted name never becomes a path; only its digest identifies the rejection.
            write("invalid-" + digest(name), receipt("", "rejected", "invalid_filename", "Inbox file name must be <32 lowercase hex>.json"));
            throw new Rejected("invalid_filename", "Inbox file name must be <32 lowercase hex>.json");
        }
        String id = name.substring(0, name.length() - 5);
        Path claimed = work.resolve(name);
        if (Files.exists(results.resolve(name)) || Files.exists(claimed)) {
            // The first receipt stays authoritative; a second turn is never started for the same id.
            Files.deleteIfExists(file);
            throw new Rejected("duplicate", "A receipt for this id already exists");
        }
        try { Files.move(file, claimed, StandardCopyOption.ATOMIC_MOVE); }
        catch (FileAlreadyExistsException race) { Files.deleteIfExists(file); throw new Rejected("duplicate", "A receipt for this id already exists"); }
        try { return parse(id, claimed); }
        catch (Rejected rejected) {
            write(id, receipt(id, "rejected", rejected.code, rejected.getMessage()));
            Files.deleteIfExists(claimed);
            throw rejected;
        }
    }
    private Request parse(String id, Path claimed) throws IOException, Rejected {
        byte[] raw = readAtMost(claimed);
        if (raw.length > MAX_FILE_BYTES) throw new Rejected("file_too_large", "Request file exceeds " + MAX_FILE_BYTES + " bytes");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(raw)).toString();
        } catch (java.nio.charset.CharacterCodingException e) { throw new Rejected("invalid_utf8", "Request file is not valid UTF-8"); }
        JSONObject request;
        try { request = StrictJson.object(text); }
        catch (IllegalArgumentException e) { throw new Rejected("invalid_json", "Request is not a strict JSON object"); }
        Object rawVersion = request.opt("version");
        boolean signed = rawVersion instanceof Integer version && version == 2;
        Set<String> fields = signed ? SIGNED_FIELDS : FIELDS;
        for (Iterator<String> keys = request.keys(); keys.hasNext();) {
            String key = keys.next();
            if (!fields.contains(key)) throw new Rejected("unexpected_field", "Request contains an unsupported field");
        }
        for (String field : fields) if (!request.has(field)) throw new Rejected("missing_field", "Missing field: " + field);
        if (!signed && (!(rawVersion instanceof Integer version) || version != VERSION)) throw new Rejected("unsupported_version", "Request version is unsupported");
        if (!(request.opt("id") instanceof String requestId) || !requestId.equals(id)) throw new Rejected("id_mismatch", "The id field must equal the file name id");
        long now = clock.getAsLong(), createdAtMs = now;
        if (!signed) {
            Object created = request.opt("createdAtMs");
            if (!(created instanceof Integer) && !(created instanceof Long)) throw new Rejected("invalid_timestamp", "createdAtMs must be an integer");
            createdAtMs = ((Number) created).longValue();
            if (createdAtMs < now - MAX_AGE_MS) throw new Rejected("stale", "Request is older than " + (MAX_AGE_MS / 1000) + " seconds");
            if (createdAtMs > now + MAX_FUTURE_MS) throw new Rejected("future_timestamp", "Request is more than " + (MAX_FUTURE_MS / 1000) + " seconds ahead");
        }
        if (!(request.opt("prompt") instanceof String prompt)) throw new Rejected("invalid_prompt", "prompt must be a string");
        if (prompt.isBlank()) throw new Rejected("prompt_empty", "prompt must not be blank");
        if (prompt.getBytes(StandardCharsets.UTF_8).length > MAX_PROMPT_BYTES) throw new Rejected("prompt_too_long", "prompt exceeds " + MAX_PROMPT_BYTES + " UTF-8 bytes");
        return new Request(id, createdAtMs, prompt, signed ? parseSignedMode(request) : null);
    }

    private static SignedMode parseSignedMode(JSONObject request) throws Rejected {
        if (!(request.opt("fullPhoneControl") instanceof Boolean flag))
            throw new Rejected("invalid_phone_control_flag", "fullPhoneControl must be a Boolean");
        if (flag) throw new Rejected("phone_control_unavailable", "Paired hosts cannot request phone control");
        if (!(request.opt("proof") instanceof String encoded) || encoded.isEmpty() || encoded.length() > MAX_PROOF_TEXT)
            throw new Rejected("invalid_proof", "Signed proof is missing or oversized");
        byte[] decoded;
        try { decoded = Base64.getDecoder().decode(encoded); }
        catch (IllegalArgumentException e) { throw new Rejected("invalid_proof", "Signed proof is not valid Base64"); }
        if (decoded.length == 0 || decoded.length > MAX_PROOF_BYTES)
            throw new Rejected("invalid_proof", "Signed proof is missing or oversized");
        return new SignedMode(decoded);
    }

    public void publishChallenge(Challenge challenge) throws IOException {
        if (challenge.expiryMs() <= clock.getAsLong()) throw new IOException("Challenge already expired");
        writeAtomic(root.resolve("challenge.json"), obj(
            "enrollmentId", challenge.enrollmentId(),
            "challenge", Base64.getEncoder().encodeToString(challenge.bytes()),
            "expiryMs", challenge.expiryMs()));
    }

    public void clearChallenge() throws IOException {
        Files.deleteIfExists(root.resolve("challenge.json"));
    }

    /** Receipt skeleton. Callers add only reviewed correlation fields (threadId, turnId, model, timestamps). */
    public JSONObject receipt(String id, String status, String code, String reason) {
        return obj("version", VERSION, "id", id, "status", status, "code", code == null ? "" : code, "reason", bounded(reason), "updatedAtMs", clock.getAsLong());
    }
    /** Publish or replace the receipt for an id atomically; a terminal receipt releases the work file. */
    public void publish(JSONObject receipt) throws IOException {
        String id = receipt.optString("id");
        if (!ID.matcher(id).matches()) throw new IOException("Receipt id is not a mailbox id");
        set(receipt, "updatedAtMs", clock.getAsLong());
        write(id, receipt);
        if (terminal(receipt.optString("status"))) Files.deleteIfExists(work.resolve(id + ".json"));
    }
    public JSONObject result(String id) {
        if (!ID.matcher(id).matches()) return null;
        Path file = results.resolve(id + ".json");
        if (!Files.isRegularFile(file)) return null;
        try {
            byte[] raw = readAtMost(file);
            if (raw.length > MAX_FILE_BYTES) return obj("id", id, "status", "unreadable");
            return new JSONObject(new String(raw, StandardCharsets.UTF_8));
        }
        catch (Exception unreadable) { return obj("id", id, "status", "unreadable"); }
    }
    private static byte[] readAtMost(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            while (output.size() <= MAX_FILE_BYTES) {
                int count = input.read(buffer, 0, Math.min(buffer.length, MAX_FILE_BYTES + 1 - output.size()));
                if (count == -1) break;
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }
    public static JSONObject set(JSONObject target, String key, Object value) {
        try { return target.put(key, value); }
        catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    public static String bounded(String reason) {
        if (reason == null) return "";
        String oneLine = reason.replaceAll("[\\r\\n\\t]+", " ").trim();
        return oneLine.length() > MAX_REASON_CHARS ? oneLine.substring(0, MAX_REASON_CHARS) : oneLine;
    }
    private void write(String name, JSONObject receipt) throws IOException {
        writeAtomic(results.resolve(name + ".json"), receipt);
    }
    private static void writeAtomic(Path target, JSONObject receipt) throws IOException {
        Path parent = target.getParent();
        Files.createDirectories(parent);
        Path pending = Files.createTempFile(parent, "." + target.getFileName() + ".", ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(pending.toFile())) { out.write(receipt.toString().getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
            Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(pending); }
    }
    private static String digest(String value) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))) hex.append(String.format("%02x", b & 255));
            return hex.substring(0, 16);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
