// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Locale;

/** What the user chose for one weather widget. No Android here. */
final class WeatherChoice {
    boolean heard, internet;
    String channel = "";    // "" = any
    String place = "";
    double lat, lon;        // rounded: nothing finer is kept or sent
    boolean us;             // Fahrenheit and mph

    static double round(double degrees) { return Math.round(degrees * 100) / 100.0; }

    static boolean onEarth(double lat, double lon) { return Math.abs(lat) <= 90 && Math.abs(lon) <= 180; }   // false for NaN

    /** Which saved forecast this widget shows. */
    String forecast() { return String.format(Locale.ROOT, "%.2f,%.2f,%s", lat, lon, us ? "us" : "si"); }

    /** Locale.ROOT matters: "40,71" would be read as two places. Two decimals are about 1 km. */
    String url() {
        return String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f", lat, lon)
                + "&hourly=temperature_2m,apparent_temperature,weather_code,is_day,precipitation_probability,wind_speed_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                + (us ? "&temperature_unit=fahrenheit&wind_speed_unit=mph" : "")
                + "&timezone=auto&timeformat=unixtime&forecast_days=4&forecast_hours=48";
    }

    static boolean usualUs(Locale l) {
        String wish = l.getUnicodeLocaleType("mu");   // the phone's own temperature setting, where it has one
        if (wish != null) return wish.startsWith("fahrenhe");
        return Arrays.asList("US", "PR", "BS", "BZ", "KY", "PW").contains(l.getCountry());
    }

    String toJson() {
        try {
            return new JSONObject().put("heard", heard).put("internet", internet).put("channel", channel)
                    .put("place", place).put("lat", lat).put("lon", lon).put("us", us).toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** Null if nothing usable was chosen yet. */
    static WeatherChoice fromJson(String s) {
        if (s == null) return null;
        try {
            JSONObject o = new JSONObject(s);
            WeatherChoice w = new WeatherChoice();
            w.heard = o.optBoolean("heard");
            w.channel = o.optString("channel");
            w.place = o.optString("place");
            w.lat = o.optDouble("lat");
            w.lon = o.optDouble("lon");
            w.us = o.optBoolean("us");
            w.internet = o.optBoolean("internet") && onEarth(w.lat, w.lon);
            return w.heard || w.internet ? w : null;
        } catch (JSONException e) { return null; }
    }
}
