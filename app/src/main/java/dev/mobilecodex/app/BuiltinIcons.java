package dev.mobilecodex.app;

import android.content.res.AssetManager;
import android.webkit.WebResourceResponse;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** CodePet artwork and stable aliases for the 32 historical logical icon URLs. */
final class BuiltinIcons {
    private static volatile Map<String,String> entries;
    static boolean isEmoteFile(String name) {
        if (name == null || !name.matches("(?:gpt|claude|gemini)/[0-9]{2}\\.(?:png|webp)")) return false;
        int index = Integer.parseInt(name.substring(name.indexOf('/')+1, name.indexOf('/')+3));
        return index >= 1 && index <= 25 && name.endsWith(Set.of(1,5,6,9,11,12,14).contains(index) ? ".webp" : ".png");
    }
    static boolean isArtFile(String name) {
        return isEmoteFile(name) || "gpt/live.png".equals(name) || "gpt/pet.webp".equals(name);
    }
    static Map<String,String> files(AssetManager assets) throws IOException {
        if (entries != null) return entries;
        synchronized (BuiltinIcons.class) {
            if (entries != null) return entries;
            try (InputStream in = assets.open("web/agent-art/manifest.json")) {
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] block=new byte[4096]; int n;
                while((n=in.read(block))!=-1)bytes.write(block,0,n);
                JSONObject icons = new JSONObject(bytes.toString(StandardCharsets.UTF_8.name())).getJSONObject("legacyIcons");
                Map<String,String> mapping = new LinkedHashMap<>();
                for (Iterator<String> names = icons.keys(); names.hasNext();) {
                    String name = names.next(), asset = icons.getString(name);
                    if (!ChatIconStore.imageName(name) || !asset.startsWith("gpt/") || !isEmoteFile(asset)) throw new IOException("Invalid bundled icon mapping");
                    mapping.put(name, asset);
                }
                if (mapping.size() != 32) throw new IOException("Incomplete bundled icon mapping");
                entries = Map.copyOf(mapping); return entries;
            } catch (Exception error) { throw new IOException("Cannot read bundled icons", error); }
        }
    }
    static InputStream openArt(AssetManager assets, String name) throws IOException {
        if (!isArtFile(name)) throw new FileNotFoundException("Unknown artwork");
        return assets.open("web/agent-art/" + name);
    }
    static WebResourceResponse artResponse(AssetManager assets, String name) throws IOException {
        return new WebResourceResponse(name.endsWith(".webp") ? "image/webp" : "image/png", null, 200, "OK",
            Map.of("Cache-Control", "no-store", "X-Content-Type-Options", "nosniff"), openArt(assets,name));
    }
    static WebResourceResponse response(AssetManager assets, String name) throws IOException {
        String file = files(assets).get(name);
        if (file == null) throw new FileNotFoundException("Unknown icon");
        return artResponse(assets,file);
    }
}
