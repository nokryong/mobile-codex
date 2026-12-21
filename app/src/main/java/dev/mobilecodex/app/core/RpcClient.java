package dev.mobilecodex.app.core;

import static dev.mobilecodex.app.core.Texts.t;
import dev.mobilecodex.app.core.DiagnosticFailure.RpcTransportClosed;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Bidirectional JSONL JSON-RPC, including server-initiated approval/tool calls. */
public final class RpcClient implements AutoCloseable {
    public static final int DEFAULT_TIMEOUT_SECONDS = 60;
    public interface Listener {
        void notification(String method, JSONObject params);
        void request(Object id, String method, JSONObject params);
        void disconnected(Throwable error);
    }
    private final BufferedReader input;
    private final OutputStream output;
    private final Listener listener;
    private final AtomicLong ids = new AtomicLong(1);
    private final Map<String, CompletableFuture<JSONObject>> pending = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(), task -> daemon(task, "codex-json-rpc-writer"));
    private final Set<CompletableFuture<Void>> pendingSends = ConcurrentHashMap.newKeySet();
    private final Object transportLock = new Object();
    private volatile boolean closed;
    private final StartupDiagnostics diagnostics;
    private volatile IOException closeError = new RpcTransportClosed(t("Codex 연결이 종료되었습니다."), null);

    public RpcClient(InputStream input, OutputStream output, Listener listener) {
        this(input, output, listener, new StartupDiagnostics());
    }
    public RpcClient(InputStream input, OutputStream output, Listener listener, StartupDiagnostics diagnostics) {
        this.diagnostics = diagnostics;
        InputStream counted = new FilterInputStream(input) {
            @Override public int read() throws IOException { int value = in.read(); if (value >= 0) diagnostics.bytes(1); return value; }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException { int count = in.read(bytes, offset, length); diagnostics.bytes(count); return count; }
        };
        this.input = new BufferedReader(new InputStreamReader(counted, StandardCharsets.UTF_8));
        this.output = output;
        this.listener = listener;
    }
    public void start() {
        daemon(this::readLoop, "codex-json-rpc").start();
    }
    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }
    public CompletableFuture<JSONObject> request(String method, JSONObject params) {
        return request(method, params, DEFAULT_TIMEOUT_SECONDS);
    }
    public CompletableFuture<JSONObject> request(String method, JSONObject params, long timeoutSeconds) {
        long id = ids.getAndIncrement();
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        String key = String.valueOf(id);
        byte[] frame = frame(Json.obj("id", id, "method", method, "params", params));
        long began = System.nanoTime();
        long budget = TimeUnit.SECONDS.toNanos(timeoutSeconds);
        Runnable write = () -> {
            synchronized (transportLock) {
                if (closed || result.isDone() || pending.get(key) != result
                        || System.nanoTime() - began >= budget) return;
                // This frame is now in flight. Its bytes may reach the peer even if
                // the request expires during write/flush. Never retry such a frame.
            }
            write(frame);
        };
        synchronized (transportLock) {
            if (closed) { result.completeExceptionally(closedException()); return result; }
            pending.put(key, result);
            ScheduledFuture<?> timeout = timer.schedule(() -> {
                if (pending.remove(key, result)) result.completeExceptionally(new DiagnosticFailure.RpcTimeout(
                    method + t(" 응답 시간 초과"), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began)));
            }, Math.max(0L, budget) - (System.nanoTime() - began), TimeUnit.NANOSECONDS);
            writer.execute(write);
            result.whenComplete((v, e) -> {
                timeout.cancel(false);
                pending.remove(key, result);
                writer.remove(write);
            });
        }
        return result;
    }
    public void notify(String method, JSONObject params) throws IOException {
        send(Json.obj("method", method, "params", params));
    }
    public void respond(Object id, JSONObject result) throws IOException {
        send(Json.obj("id", id, "result", result));
    }
    public void reject(Object id, String message) throws IOException {
        send(Json.obj("id", id, "error", Json.obj("code", -32601, "message", message)));
    }
    private void send(JSONObject value) throws IOException {
        byte[] frame = frame(value);
        CompletableFuture<Void> sent = new CompletableFuture<>();
        synchronized (transportLock) {
            if (closed) throw closedException();
            pendingSends.add(sent);
            writer.execute(() -> {
                synchronized (transportLock) {
                    if (closed) return;
                }
                if (write(frame)) sent.complete(null);
            });
        }
        try { sent.join(); }
        catch (CompletionException e) { throw (IOException) e.getCause(); }
        finally { pendingSends.remove(sent); }
    }
    private static byte[] frame(JSONObject value) {
        return (value.toString() + '\n').getBytes(StandardCharsets.UTF_8);
    }
    private boolean write(byte[] frame) {
        try {
            output.write(frame); output.flush(); diagnostics.written();
            return true;
        } catch (IOException e) {
            disconnect(new RpcTransportClosed(t("Codex 통신이 끊겼습니다."), e));
            return false;
        }
    }
    private void readLoop() {
        Throwable cause = new EOFException(t("Codex 실행이 종료되었습니다."));
        try {
            while (!closed) {
                String line = limitedLine();
                if (line == null) break;
                diagnostics.line();
                if (!line.isBlank()) {
                    JSONObject message;
                    // Ignore unframed output, but do not hide failures in protocol handling.
                    try { message = Json.parse(line); }
                    catch (RuntimeException invalidJson) { diagnostics.invalid(); continue; }
                    accept(message);
                }
            }
        } catch (Exception e) { cause = e; }
        disconnect(safeDisconnectCause(cause));
    }
    private String limitedLine() throws IOException {
        StringBuilder line = new StringBuilder();
        int ch;
        while ((ch = input.read()) != -1) {
            if (ch == '\n') return line.toString();
            if (line.length() >= 8 * 1024 * 1024) throw new IOException(t("Codex 응답이 8 MiB 제한을 초과했습니다."));
            line.append((char) ch);
        }
        return line.length() == 0 ? null : line.toString();
    }
    public void accept(JSONObject msg) {
        String method = msg.optString("method", "");
        JSONObject params = msg.optJSONObject("params");
        if (params == null) params = new JSONObject();
        Object id = msg.opt("id");
        if (!method.isEmpty()) {
            if (id != null && id != JSONObject.NULL) listener.request(id, method, params);
            else listener.notification(method, params);
            return;
        }
        CompletableFuture<JSONObject> target = pending.remove(String.valueOf(id));
        if (target == null) { diagnostics.unmatched(); return; }
        JSONObject error = msg.optJSONObject("error");
        if (error != null) target.completeExceptionally(new DiagnosticFailure.RpcFailure(error.optString("message", t("Codex 요청 실패")), error));
        else {
            JSONObject result = msg.optJSONObject("result");
            target.complete(result == null ? new JSONObject() : result);
        }
    }
    public boolean isClosed() { return closed; }
    private IOException closedException() {
        IOException error = closeError;
        return error instanceof RpcTransportClosed
            ? new RpcTransportClosed(error.getMessage(), error.getCause())
            : new IOException(error.getMessage(), error.getCause());
    }
    private static IOException safeDisconnectCause(Throwable error) {
        if (error instanceof EOFException) return new RpcTransportClosed(t("Codex 실행이 종료되어 연결이 끊겼습니다."), null);
        String message = error == null ? t("Codex 연결이 종료되었습니다.") : error.getMessage();
        if (message != null && message.contains("8 MiB")) return new IOException(message);
        return new RpcTransportClosed(t("Codex 통신이 끊겼습니다."), null);
    }
    private void disconnect(IOException error) {
        if (!closeInternal(error)) return;
        listener.disconnected(error);
    }
    private boolean closeInternal(IOException error) {
        synchronized (transportLock) {
            if (closed) return false;
            closed = true; closeError = error;
        }
        timer.shutdownNow();
        writer.getQueue().clear();
        writer.shutdown();
        // A pipe's close can wait on a blocked write. Let callers and the process
        // owner proceed with teardown without waiting for the stream.
        daemon(() -> {
            try { output.close(); } catch (IOException ignored) {}
        }, "codex-json-rpc-close").start();
        pending.values().forEach(f -> f.completeExceptionally(closedException()));
        pending.clear();
        pendingSends.forEach(f -> f.completeExceptionally(closedException()));
        return true;
    }
    @Override public void close() {
        closeInternal(new RpcTransportClosed(t("Codex 연결이 종료되었습니다."), null));
    }
}
