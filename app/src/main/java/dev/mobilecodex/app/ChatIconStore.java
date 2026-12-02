package dev.mobilecodex.app;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Image-only same-origin route for ChatGPT web. No Firebase or old image-cache reads. */
final class ChatIconStore {
    static final String PREFIX = "/__mobile_codex_icons__/";
    private final Context context;
    ChatIconStore(Context context) { this.context = context; }
    static boolean imageName(String name) { return name != null && name.matches("[0-9]{2}-[a-z]+(?:-[a-z]+)*\\.png"); }
    WebResourceResponse intercept(Uri uri) {
        if (!ChatWebActivity.official(uri) || uri.getPath() == null || !uri.getPath().startsWith(PREFIX)) return null;
        String name = uri.getPath().substring(PREFIX.length());
        if (uri.getQuery() != null) return denied();
        try {
            if (name.startsWith("new/") && BuiltinIcons.isEmoteFile("gpt/" + name.substring(4)))
                return BuiltinIcons.artResponse(context.getAssets(), "gpt/" + name.substring(4));
            if (imageName(name)) return BuiltinIcons.response(context.getAssets(),name);
        } catch (IOException ignored) {}
        return denied();
    }
    private static WebResourceResponse denied() {
        return new WebResourceResponse("text/plain", StandardCharsets.UTF_8.name(), 404, "Not Found", Map.of(), new ByteArrayInputStream(new byte[0]));
    }
}
