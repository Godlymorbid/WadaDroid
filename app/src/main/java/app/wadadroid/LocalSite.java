// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.res.AssetManager;
import android.net.Network;
import android.net.Uri;
import android.os.SystemClock;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Serves the bundled page at http://localhost/ without a real server: every request to that
 * origin is answered here. localhost counts as a secure context (location works) and, being
 * http, may still open a radio's plain ws:// address.
 *
 * Map tiles and the Store are relative URLs in the page; as on wadamesh's own site they are
 * passed on to its servers, and only for the paths the page needs (web/scripts/serve.py).
 * What comes back is kept ({@link Saved}), so that it is there without internet the next time.
 */
class LocalSite {
    static final String ORIGIN = "http://localhost";
    private static final String UPSTREAM = "https://app.wadamesh.com";
    private static final Pattern TILE = Pattern.compile("/tiles/((?:[a-z]+/)?\\d{1,2}/\\d{1,7}/\\d{1,7}\\.(?:jpg|png))");
    private static final Pattern HEIGHTS = Pattern.compile("/tiles/elev\\?locations=[0-9.,|%C-]{1,1400}");
    private static final Pattern CATALOG = Pattern.compile("/fw/apps/(apps\\.json|langs\\.json|lang/[a-z]{2}(?:-[a-z]{2})?\\.lang)");
    private static final Pattern VERSIONED = Pattern.compile(
            "/fw/apps/([A-Za-z0-9_-]{1,20}/[0-9][0-9.]{0,7}/[A-Za-z0-9_-][A-Za-z0-9._-]{0,39}"
                    + "|lang/[0-9][0-9.]{0,7}/[a-z]{2}(?:-[a-z]{2})?\\.lang)");
    private static final int CONNECT_MS = 6000, READ_MS = 8000, ALL_MS = 12000, MAX = 8 << 20;

    private final AssetManager assets;
    private final Saved saved;
    private final Maps maps;
    private final Net net;

    LocalSite(AssetManager assets, Saved saved, Maps maps, Net net) {
        this.assets = assets;
        this.saved = saved;
        this.maps = maps;
        this.net = net;
    }

    static boolean isLocal(Uri u) {
        return "http".equals(u.getScheme()) && "localhost".equals(u.getHost()) && u.getPort() == -1;
    }

    WebResourceResponse handle(WebResourceRequest r) {
        Uri u = r.getUrl();
        if (!isLocal(u)) return null;
        String path = u.getEncodedPath();
        if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
        if (path.startsWith("/tiles/") || path.startsWith("/fw/"))
            return remote(path, u.getEncodedQuery() == null ? path : path + "?" + u.getEncodedQuery());
        if (path.contains("..")) return error(404, "Not Found");
        try {
            InputStream in = assets.open("web" + path);
            return reply(type(path), in);
        } catch (IOException e) {
            return error(404, "Not Found");
        }
    }

    /**
     * What never changes (a tile, a height, a numbered version) comes from the phone if it is there.
     * The Store's lists come from the internet if there is any, else as they were last time.
     */
    private WebResourceResponse remote(String path, String full) {
        Matcher tile = TILE.matcher(path), app = VERSIONED.matcher(path), list = CATALOG.matcher(path);
        String name;
        boolean changes = false;
        if (tile.matches()) { full = path; name = "tiles/" + tile.group(1); }
        else if (HEIGHTS.matcher(full).matches()) name = "heights/" + hash(full) + ".json";
        else if (app.matches()) { full = path; name = "store/" + app.group(1); }
        else if (list.matches()) { full = path; name = "store/" + list.group(1); changes = true; }
        else return error(404, "Not Found");

        byte[] kept = changes ? null : tile.matches() ? tile(tile.group(1)) : saved.get(name);
        if (kept != null) return reply(name, kept);
        Network n = net.usable();
        int code = 504;
        if (n != null) {
            long begun = SystemClock.elapsedRealtime();
            try {
                byte[][] body = new byte[1][];
                code = fetch(n, full, body);
                net.worked();
                if (code == 200) {
                    // Half a tile would be drawn as one, now and every time after.
                    if (!name.endsWith(".jpg") || Jpeg.isTile(body[0])) saved.put(name, body[0]);
                    return reply(name, body[0]);
                }
            } catch (IOException e) {
                net.failed(n, begun);
                code = 504;
            }
        }
        kept = changes ? saved.get(name) : null;
        return kept != null ? reply(name, kept) : error(code, code == 504 ? "Offline" : "Upstream");
    }

    /** What came from the internet is kept as it was; only the page sees this app's name in it. */
    private static WebResourceResponse reply(String name, byte[] body) {
        return reply(type(name), new ByteArrayInputStream(name.endsWith(".lang") ? Names.inLanguage(body) : body));
    }

    /** A map tile that is on this phone ("12/3423/1763.jpg", "topo/..."), or null. */
    byte[] tile(String name) {
        byte[] b = saved.get("tiles/" + name);
        if (b != null) return b;
        String[] p = name.substring(0, name.lastIndexOf('.')).split("/");
        if (p.length != 3) return null;   // the user's maps are street maps, not topo ones
        int z = Integer.parseInt(p[0]), x = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]);
        return z > 22 || x >= 1 << z || y >= 1 << z ? null : maps.tile(z, x, y);
    }

    /** Is there internet again? The same piece of the whole world for everyone, which says nothing about the user. */
    static void probe(Network n) throws IOException { fetch(n, "/tiles/0/0/0.jpg", new byte[1][]); }

    static final int GOT = 0, REFUSED = 1, NO_INTERNET = 2;

    /** Gets a street map tile from the internet and keeps it. Not on the main thread. */
    int fetchTile(String name) {
        int code = remote("/tiles/" + name, "/tiles/" + name).getStatusCode();
        return saved.has("tiles/" + name) ? GOT : code == 504 ? NO_INTERNET : REFUSED;
    }

    static boolean isTileName(String name) { return TILE.matcher("/tiles/" + name).matches(); }

    private static final ExecutorService THREADS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "fetch");
        t.setDaemon(true);
        return t;
    });

    /**
     * The whole body, or an exception: a connection that crawls is no better than none. The limit is for all of it:
     * Android's own begins anew for each address the server has, and only then does the map stop waiting.
     */
    private static int fetch(Network n, String path, byte[][] body) throws IOException {
        Future<Integer> f = THREADS.submit(() -> load(n, path, body));
        try { return f.get(ALL_MS, TimeUnit.MILLISECONDS); }
        catch (TimeoutException | InterruptedException e) { throw new IOException("too slow"); }
        catch (ExecutionException e) { throw new IOException(e.getCause()); }
    }

    private static int load(Network n, String path, byte[][] body) throws IOException {
        long end = SystemClock.elapsedRealtime() + ALL_MS;
        HttpURLConnection c = (HttpURLConnection) n.openConnection(new URL(UPSTREAM + path));
        c.setConnectTimeout(CONNECT_MS);
        c.setReadTimeout(READ_MS);
        c.setRequestProperty("User-Agent", "WadaDroid/" + BuildConfig.VERSION_NAME);
        int code = c.getResponseCode();
        InputStream s = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
        if (s != null) {
            try (InputStream in = s) {   // read to the end, also an error page: the connection is used again
                byte[] b = new byte[16384];
                for (int k; (k = in.read(b)) > 0; ) {
                    out.write(b, 0, k);
                    if (out.size() > MAX || SystemClock.elapsedRealtime() > end) { c.disconnect(); throw new IOException("too slow"); }
                }
            }
        }
        int length = c.getContentLength();
        if (code == 200 && length >= 0 && length != out.size()) throw new IOException("cut off");
        body[0] = out.toByteArray();
        return code == 200 || code >= 400 ? code : 502;
    }

    private static String hash(String s) {
        try {
            StringBuilder h = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8))) h.append(String.format("%02x", b));
            return h.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static WebResourceResponse error(int code, String why) {
        return reply(code, why, "text/plain", "no-store", new ByteArrayInputStream(new byte[0]));
    }

    private static WebResourceResponse reply(String type, InputStream in) { return reply(200, "OK", type, "no-cache", in); }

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
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".wasm")) return "application/wasm";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg")) return "image/jpeg";
        if (p.endsWith(".webmanifest")) return "application/manifest+json";
        return "application/octet-stream";
    }
}