package dev.mobilecodex.app.core;

/** Coarse, allow-listed signals from the pinned Codex device-code completion protocol.
 *  The error field is free-form: never retain it or infer a reason from arbitrary keywords. */
public final class LoginResultCategory {
    private LoginResultCategory() {}

    public static String classify(String error) {
        if (error == null) return "unknown";
        if (error.equals("Login was not completed")) return "cancelled";
        if (error.equals("device auth timed out after 15 minutes")) return "timeout";
        // These prefixes are constructed by the pinned runtime at the respective boundaries.
        if (error.startsWith("device code exchange failed: ")) return "token_exchange";
        String prefix = "device auth failed with status ";
        if (!error.startsWith(prefix)) return "unknown";
        String status = error.substring(prefix.length());
        if (!status.matches("[1-5][0-9]{2}(?: [A-Za-z][A-Za-z -]{0,63})?")) return "unknown";
        int code = Integer.parseInt(status.substring(0, 3));
        if (code == 429) return "device_poll_rate_limited";
        if (code >= 500) return "device_poll_server_error";
        if (code >= 300) return "device_poll_http";
        return "unknown";
    }
}
