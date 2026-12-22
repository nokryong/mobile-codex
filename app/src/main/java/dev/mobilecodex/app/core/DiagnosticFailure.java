package dev.mobilecodex.app.core;

import java.io.IOException;
import org.json.JSONObject;
import static dev.mobilecodex.app.core.Json.*;

/** A frozen measurement of this failure, never a cache for the next operation. */
public final class DiagnosticFailure extends IOException {
    private final Object operation;
    private final JSONObject snapshot;

    public DiagnosticFailure(String message, Throwable cause, Object operation, JSONObject snapshot) {
        super(message, cause);
        this.operation = operation;
        this.snapshot = parse(snapshot.toString());
    }

    /** Discard explicit input refusals, not a measured failure that happened to wrap one. */
    public static JSONObject actionSnapshot(Throwable failure, Object operation) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof DiagnosticFailure) break;
            if (cause instanceof InputRejected) return null;
        }
        return snapshot(failure, operation);
    }

    public static JSONObject snapshot(Throwable failure, Object operation) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof DiagnosticFailure measured) {
                if (measured.operation == operation) return parse(measured.snapshot.toString());
                return generic("operation_failed");
            }
        }
        cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof RpcFailure remote) return generic(remote.category);
            if (cause instanceof RpcTransportClosed) return generic("transport_closed");
            if (cause instanceof StorageFailure) return generic("storage_failure");
            if (cause instanceof RpcTimeout timeout) return obj("errorCode", "request_timeout", "stage", "unknown",
                "homeKind", "unknown", "elapsedMs", timeout.elapsedMs);
            if (cause instanceof java.util.concurrent.TimeoutException || cause instanceof java.net.SocketTimeoutException) return generic("request_timeout");
            if (cause instanceof SecurityException) return generic("permission_denied");
            if (cause instanceof org.json.JSONException) return generic("invalid_response");
            if (cause instanceof java.nio.file.FileSystemException) return generic("storage_failure");
            if (cause instanceof IOException && cause.getCause() == null) return generic("io_failure");
        }
        return generic("operation_failed");
    }
    private static JSONObject generic(String code) {
        return obj("errorCode", code, "stage", "unknown", "homeKind", "unknown");
    }
    /** Frame the failure before rollback can change the home or start another process. */
    public static DiagnosticFailure login(Throwable error, Object operation, String stage, String homeKind, Long elapsedMs) throws org.json.JSONException {
        JSONObject measured = error == null ? generic("login_failed") : snapshot(error, operation);
        if ("unknown".equals(measured.optString("stage"))) {
            measured.put("stage", stage);
            measured.put("homeKind", homeKind);
        }
        measured.put("elapsedMs", elapsedMs == null ? JSONObject.NULL : elapsedMs);
        String kind = loginFailureKind(error, operation);
        if ("busy".equals(kind)) measured.put("errorCode", "login_failed");
        measured.put("failureKind", kind);
        return new DiagnosticFailure(error == null ? null : error.getMessage(), error, operation, measured);
    }
    /** Completion notifications carry only a free-form upstream error. Freeze a coarse
     *  classification without copying any message, code, token, URL or account data. */
    public static DiagnosticFailure loginResult(String error, Object operation, String homeKind, Long elapsedMs) throws org.json.JSONException {
        DiagnosticFailure result = login(null, operation, "login_result", homeKind, elapsedMs);
        JSONObject measured = snapshot(result, operation);
        measured.put("failureKind", LoginResultCategory.classify(error));
        return new DiagnosticFailure(null, null, operation, measured);
    }
    private static String loginFailureKind(Throwable cause, Object operation) {
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof DiagnosticFailure measured && measured.operation != operation) break;
            if (cause instanceof EngineBusy) return "busy";
            if (cause instanceof java.nio.file.NoSuchFileException) return "file_missing";
            if (cause instanceof java.nio.file.AccessDeniedException || cause instanceof SecurityException) return "permission_denied";
            if (cause instanceof java.util.concurrent.TimeoutException || cause instanceof java.net.SocketTimeoutException) return "timeout";
        }
        // FileNotFoundException, plain IOException and login/completed text can each have multiple causes.
        return "unknown";
    }
    /** The existing error is shown to the user; no failure report is recorded. */
    public static final class InputRejected extends IOException {
        public InputRejected(String message) { super(message); }
    }
    /** Keep the timeout type for startup and ambiguous-turn recovery; never report the RPC method. */
    static final class RpcTimeout extends java.util.concurrent.TimeoutException {
        final long elapsedMs;
        RpcTimeout(String message, long elapsedMs) {
            super(message);
            this.elapsedMs = Math.max(0, Math.min(600000, elapsedMs)) / 100 * 100;
        }
    }
    static final class RpcTransportClosed extends IOException {
        RpcTransportClosed(String message, Throwable cause) { super(message, cause); }
    }
    public static final class EngineBusy extends IOException {
        public EngineBusy(String message) { super(message); }
    }
    public static final class StorageFailure extends IOException {
        public StorageFailure(String message, Throwable cause) { super(message, cause); }
    }
    /** UI retains the upstream message; diagnostics retain only a fixed classification. */
    public static final class RpcFailure extends IOException {
        final String category;
        private final Number code;
        public RpcFailure(String message, JSONObject error) {
            super(message);
            category = remoteCategory(error);
            Object rawCode = error == null ? null : error.opt("code");
            code = rawCode instanceof Number number ? number : null;
        }
        public boolean hasCode(int expected) { return code != null && code.doubleValue() == expected; }
    }
    public static String remoteCategory(JSONObject error) {
        if (error == null) return "turn_failed";
        Object code = error.opt("code");
        if (code instanceof Number) {
            long numeric = ((Number) code).longValue();
            if (((Number) code).doubleValue() != numeric || numeric < Integer.MIN_VALUE || numeric > Integer.MAX_VALUE) return "rpc_rejected";
            return switch ((int) numeric) {
                case -32700, -32600, -32602 -> "rpc_invalid_request";
                case -32601 -> "rpc_method_missing";
                case -32603 -> "rpc_internal";
                default -> "rpc_rejected";
            };
        }
        // Only exact, documented engine categories are mapped; arbitrary strings are discarded.
        Object info = error.opt("codexErrorInfo");
        String name = info instanceof String ? (String) info : info instanceof JSONObject object && object.length() == 1 ? object.keys().next() : "";
        return switch (name) {
            case "contextWindowExceeded" -> "context_limit";
            case "usageLimitExceeded" -> "usage_limit";
            case "httpConnectionFailed", "responseStreamConnectionFailed", "responseStreamDisconnected", "responseTooManyFailedAttempts" -> "upstream_connection";
            case "unauthorized" -> "upstream_auth";
            case "badRequest" -> "upstream_bad_request";
            case "internalServerError" -> "upstream_internal";
            case "sandboxError" -> "sandbox_failure";
            default -> "turn_failed";
        };
    }
}
