package dev.mobilecodex.app;

import android.app.Application;
import android.content.res.AssetManager;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ChatIconAssetTest {
    @Test public void everyStylesheetAndScriptLinkedFromThePagePassesTheWebViewRoute() throws Exception {
        AssetManager assets = RuntimeEnvironment.getApplication().getAssets();
        String html;
        try (java.io.InputStream input = assets.open("web/index.html")) {
            html = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        java.util.regex.Matcher links = java.util.regex.Pattern.compile("(?:href|src)=\"([^\"#]+\\.(?:css|js))\"").matcher(html);
        int count = 0;
        boolean designStylesheet = false;
        while (links.find()) {
            String path = "/" + links.group(1);
            WebResourceResponse response = MainActivity.packagedUiResponse(assets,
                Uri.parse("https://appassets.androidplatform.net" + path));
            assertEquals(path, 200, response.getStatusCode());
            assertEquals(path, path.endsWith(".css") ? "text/css" : "application/javascript", response.getMimeType());
            try (java.io.InputStream input = response.getData()) { assertTrue(path, input.read() >= 0); }
            designStylesheet |= path.equals("/visual-system.css");
            count++;
        }
        assertTrue("The linked design stylesheet must be served", designStylesheet);
        assertTrue("The page's linked assets were checked", count > 1);
    }

    @Test public void packagedUiRouteKeepsUnknownPathsAndRemoteOriginsBlocked() {
        AssetManager assets = RuntimeEnvironment.getApplication().getAssets();
        for (String url : new String[]{
                "https://appassets.androidplatform.net/other.css",
                "https://appassets.androidplatform.net/visual-system.css/extra",
                "https://appassets.androidplatform.net/../visual-system.css",
                "https://appassets.androidplatform.net/chat-web-custom.js",
                "https://appassets.androidplatform.net/legal/LICENSE",
                "http://appassets.androidplatform.net/visual-system.css",
                "https://evil.example/visual-system.css"}) {
            assertEquals(url, 403, MainActivity.packagedUiResponse(assets, Uri.parse(url)).getStatusCode());
        }
    }

    @Test public void all75CodePetEmotesAnd32CompatibilityAliasesOpen() throws Exception {
        AssetManager assets=RuntimeEnvironment.getApplication().getAssets();
        java.util.Map<String,String> names=BuiltinIcons.files(assets);
        assertEquals(32,names.size());
        for(String name:names.keySet()) {
            assertTrue(MainActivity.isChatIconPath("/chat-icons/"+name));
            try(java.io.InputStream in=BuiltinIcons.response(assets,name).getData()) { assertTrue(in.read()>=0); }
        }
        int count=0;
        for(String folder:new String[]{"gpt","claude","gemini"}) for(int index=1;index<=25;index++) {
            String path=String.format(java.util.Locale.ROOT,"/agent-art/%s/%02d.%s",folder,index,
                java.util.Set.of(1,5,6,9,11,12,14).contains(index)?"webp":"png");
            WebResourceResponse response=MainActivity.packagedArtResponse(assets,Uri.parse("https://"+MainActivity.HOST+path));
            assertEquals(path,200,response.getStatusCode());
            assertEquals(path.endsWith(".webp")?"image/webp":"image/png",response.getMimeType());
            try(java.io.InputStream in=response.getData()) {
                android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                android.graphics.BitmapFactory.decodeStream(in,null,bounds);
                assertTrue(path,bounds.outWidth>0&&bounds.outHeight>0);
            }
            count++;
        }
        assertEquals(75,count);
        for(String file:new String[]{"gpt/live.png","gpt/pet.webp"}) {
            try(java.io.InputStream in=BuiltinIcons.openArt(assets,file)) { assertTrue(in.read()>=0); }
        }
        assertThrows(java.io.IOException.class,()->BuiltinIcons.response(assets,"../auth.json"));
        for(String path:new String[]{"/agent-art/gpt/../01.webp","/agent-art/gpt/99.webp","/agent-art/gpt/01.png","/agent-art/other/01.webp","/agent-art/manifest.json"})
            assertEquals(path,403,MainActivity.packagedArtResponse(assets,Uri.parse("https://"+MainActivity.HOST+path)).getStatusCode());
    }

    @Test public void officialWebUsesNewBundledArtworkWithoutFirebase() throws Exception {
        ChatIconStore store=new ChatIconStore(RuntimeEnvironment.getApplication());
        WebResourceResponse res=store.intercept(Uri.parse("https://chatgpt.com/__mobile_codex_icons__/new/01.webp"));
        assertEquals(200,res.getStatusCode()); assertEquals("image/webp",res.getMimeType());
        try(java.io.InputStream in=res.getData()){assertTrue(in.read()>=0);}
        assertEquals(404,store.intercept(Uri.parse("https://chatgpt.com/__mobile_codex_icons__/new/99.webp")).getStatusCode());
        assertNull(store.intercept(Uri.parse("https://evil.example/__mobile_codex_icons__/new/01.webp")));
    }

    @Test public void iconRouteRejectsTraversalAndNonPngPaths() {
        for (String path : new String[]{null,"/chat-icons/../auth.json","/chat-icons/23-not-allowed.png/extra",
                "/chat-icons/23-not-allowed.svg","/chat-icons/23-not--allowed.png","/other/23-not-allowed.png"}) {
            assertFalse(String.valueOf(path), MainActivity.isChatIconPath(path));
        }
    }

    @Test public void packagedLogoPassesTheWebViewRouteAndOpens() throws Exception {
        AssetManager assets = RuntimeEnvironment.getApplication().getAssets();
        WebResourceResponse response = MainActivity.packagedLogoResponse(assets,
            Uri.parse("https://appassets.androidplatform.net/codex-logo.png"));
        assertEquals(200, response.getStatusCode());
        assertEquals("image/png", response.getMimeType());
        assertArrayEquals("codex-logo.png", new byte[]{(byte)137,80,78,71,13,10,26,10}, response.getData().readNBytes(8));
        for (String url : new String[]{
                "https://appassets.androidplatform.net/codex-logo.png/extra",
                "https://appassets.androidplatform.net/logo.png",
                "http://appassets.androidplatform.net/codex-logo.png",
                "https://evil.example/codex-logo.png"}) {
            WebResourceResponse denied = MainActivity.packagedLogoResponse(assets, Uri.parse(url));
            assertEquals(url, 403, denied.getStatusCode());
        }
    }
}
