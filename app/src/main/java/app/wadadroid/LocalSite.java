// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.res.AssetManager;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Serves the bundled page at http://localhost/ without a real server: every request to that
 * origin is answered here. localhost counts as a secure context (location works) and, being
 * http, may still open a radio's plain ws:// address.
 *
 * Map tiles and the Store are relative URLs in the page; as on wadamesh's own site they are
 * passed on to its servers, and only for the paths the page needs (web/scripts/serve.py).
 */
class LocalSite {
    static final String ORIGIN = "http://localhost";
    private static final String UPSTREAM = "https://app.wadamesh.com";
    private static final Pattern TILE = Pattern.compile(
            "/tiles(/(?:[a-z]+/)?\\d{1,2}/\\d{1,7}/\\d{1,7}\\.(?:jpg|png)|/elev\\?locations=[0-9.,|%C-]{1,1400})");
    private static final Pattern STORE = Pattern.compile(
            "/fw/apps/(apps\\.json|langs\\.json|[A-Za-z0-9_-]{1,20}/[0-9][0-9.]{0,7}/[A-Za-z0-9_-][A-Za-z0-9._-]{0,39}"
                    + "|lang/(?:[0-9][0-9.]{0,7}/)?[a-z]{2}(?:-[a-z]{2})?\\.lang)");

    private final AssetManager assets;

    LocalSite(AssetManager assets) { this.assets = assets; }

    static boolean isLocal(Uri u) {
        return "http".equals(u.getScheme()) && "localhost".equals(u.getHost()) && u.getPort() == -1;
    }

    WebResourceResponse handle(WebResourceRequest r) {
        Uri u = r.getUrl();
        if (!isLocal(u)) return null;
        String path = u.getEncodedPath();
        if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
        if (path.startsWith("/tiles/") || path.startsWith("/fw/")) {
            String full = u.getEncodedQuery() == null ? path : path + "?" + u.getEncodedQuery();
            boolean ok = TILE.matcher(full).matches() || STORE.matcher(path).matches();
            return ok ? fetch(TILE.matcher(full).matches() ? full : path) : error(404, "Not Found");
        }
        if (path.contains("..")) return error(404, "Not Found");
        try {
            InputStream in = assets.open("web" + path);
            return reply(200, "OK", type(path), "no-cache", in);
        } catch (IOException e) {
            return error(404, "Not Found");
        }
    }

    private static WebResourceResponse fetch(String path) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(UPSTREAM + path).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "WadaDroid/" + BuildConfig.VERSION_NAME);
            int code = c.getResponseCode();
            if (code != 200) { c.disconnect(); return error(code >= 400 ? code : 502, "Upstream"); }
            String t = c.getContentType();
            if (t == null) t = "application/octet-stream";
            int semi = t.indexOf(';');
            return reply(200, "OK", semi > 0 ? t.substring(0, semi) : t, "no-cache", c.getInputStream());
        } catch (IOException e) {
            return error(502, "Offline");
        }
    }

    private static WebResourceResponse error(int code, String why) {
        return reply(code, why, "text/plain", "no-store", new ByteArrayInputStream(new byte[0]));
    }

    private static WebResourceResponse reply(int code, String why, String type, String cache, InputStream in) {
        Map<String, String> h = new HashMap<>();
        h.put("Cache-Control", cache);
        boolean text = type.startsWith("text/") || type.endsWith("json");
        return new WebResourceResponse(type, text ? "utf-8" : null, code, why, h, in);
    }

    private static String type(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".wasm")) return "application/wasm";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".webmanifest")) return "application/manifest+json";
        return "application/octet-stream";
    }
}
