// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** Forecasts from Open-Meteo.com (CC BY 4.0), as saved on the phone, and how to get them. */
final class Weather {
    private static final int MAX = 1 << 20;

    /** The server refused. retryAfter is in seconds, 0 when it gave none. */
    static final class Refused extends IOException {
        private static final long serialVersionUID = 1;
        final int code;
        final long retryAfter;
        Refused(int code, long retryAfter) {
            super("HTTP " + code);
            this.code = code;
            this.retryAfter = retryAfter;
        }
    }

    private Weather() { }

    // ---- saved ----

    static WeatherChoice choice(Context c, int id) { return WeatherChoice.fromJson(WidgetKit.prefs(c).getString("weather " + id, null)); }

    static void choose(Context c, int id, WeatherChoice w) {
        WidgetKit.prefs(c).edit().putString("weather " + id, w.toJson()).apply();
        tidy(c);
    }

    /** The last forecast for this place, or null. */
    static Forecast saved(Context c, WeatherChoice w) {
        String s = WidgetKit.prefs(c).getString("forecast " + w.forecast(), null);
        if (s == null) return null;
        try {
            JSONObject o = new JSONObject(s);
            return new Forecast(o.getJSONObject("data"), o.getLong("at"));
        } catch (JSONException e) { return null; }
    }

    static void save(Context c, WeatherChoice w, JSONObject data, long at) throws JSONException {
        new Forecast(data, at);   // throws if it cannot be shown
        WidgetKit.prefs(c).edit().putString("forecast " + w.forecast(), new JSONObject().put("at", at).put("data", data).toString())
                .remove("wait " + w.forecast()).apply();
    }

    /** The server wants no more questions about this place before then. */
    static long notBefore(Context c, WeatherChoice w) { return WidgetKit.prefs(c).getLong("wait " + w.forecast(), 0); }
    static void notBefore(Context c, WeatherChoice w, long t) { WidgetKit.prefs(c).edit().putLong("wait " + w.forecast(), t).apply(); }

    /** Drops what no widget uses any more. */
    static void tidy(Context c, int... gone) {
        SharedPreferences p = WidgetKit.prefs(c);
        SharedPreferences.Editor e = p.edit();
        for (int id : gone) e.remove("weather " + id);
        Set<String> used = new HashSet<>(), lost = new HashSet<>();
        for (int id : gone) lost.add("weather " + id);
        for (String k : p.getAll().keySet()) {
            WeatherChoice w = k.startsWith("weather ") && !lost.contains(k) ? WeatherChoice.fromJson(p.getString(k, null)) : null;
            if (w != null && w.internet) used.add(w.forecast());
        }
        for (String k : p.getAll().keySet())
            if ((k.startsWith("forecast ") || k.startsWith("wait ")) && !used.contains(k.substring(k.indexOf(' ') + 1))) e.remove(k);
        e.apply();
    }

    // ---- from the internet: never on the main thread ----

    static String searchUrl(String text) {
        String language = Locale.getDefault().getLanguage();
        return "https://geocoding-api.open-meteo.com/v1/search?count=10&format=json&language="
                + (language.isEmpty() ? "en" : language) + "&name=" + Uri.encode(text.trim());
    }

    static Network network(Context c) { return c.getSystemService(ConnectivityManager.class).getActiveNetwork(); }

    /** The network is named: the app itself may be on a radio's Wi-Fi without internet, see {@link WifiRoute}. */
    static JSONObject get(Network n, String url) throws IOException, JSONException {
        if (n == null) throw new IOException("no network");
        HttpURLConnection c = (HttpURLConnection) n.openConnection(new URL(url));
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "WadaDroid/" + BuildConfig.VERSION_NAME);
            int code = c.getResponseCode();
            if (code != 200) throw new Refused(code, Math.max(0, c.getHeaderFieldLong("Retry-After", 0)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            try (InputStream in = c.getInputStream()) {
                for (int k; (k = in.read(b)) >= 0; ) {
                    out.write(b, 0, k);
                    if (out.size() > MAX) throw new IOException("too much");
                }
            }
            return new JSONObject(out.toString("UTF-8"));   // throws if it was cut off
        } catch (StackOverflowError e) {   // Android's reader has no limit for brackets in brackets
            throw new IOException("nested too deep");
        } finally {
            c.disconnect();
        }
    }

    // ---- where the phone is, for the setup screen ----

    /** The newest position the phone already has. Never asks; null is normal. */
    @SuppressLint("MissingPermission")
    static Location lastKnown(Context c) {
        LocationManager m = c.getSystemService(LocationManager.class);
        Location best = null;
        for (String p : m.getAllProviders()) {
            try {
                Location l = m.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException ignored) { }   // not allowed, or it wants the precise permission
        }
        return best;
    }

    /** One fresh position. Answers once, maybe with null. */
    @TargetApi(30)
    @SuppressLint("MissingPermission")
    static void current(Context c, Consumer<Location> done) {
        LocationManager m = c.getSystemService(LocationManager.class);
        for (String p : new String[]{"fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER}) {
            if (!m.getAllProviders().contains(p) || !m.isProviderEnabled(p)) continue;
            try {
                m.getCurrentLocation(p, null, c.getMainExecutor(), done);
                return;
            } catch (SecurityException ignored) { }
        }
        done.accept(null);   // Location is switched off, or nothing we may use
    }
}
