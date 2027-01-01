// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.Locale;

/** Chooses what a weather widget shows: what was measured nearby and heard on the mesh, or the forecast. */
final class WeatherLook {
    /** Why there is nothing to show. */
    enum Empty { NO, WAITING, OLD_FORECAST, NOTHING_HEARD, OLD_POST }
    static final long FRESH_POST = 3 * 3600000L;

    Empty empty = Empty.NO;
    String temp = "", words = "", more = "", from = "";
    long at;             // when it was measured or fetched
    boolean heard;
    int hour = -1;       // of the forecast, also when a post is shown above it; -1 = no usable forecast

    static WeatherLook of(WeatherChoice w, Forecast f, MeshData d, long now) {
        WeatherLook l = new WeatherLook();
        MeshData.Post post = w.heard ? newest(d, w.channel) : null;
        boolean old = post != null && now - post.time() >= Forecast.TOO_OLD;
        if (w.internet && f != null) l.hour = f.hourAt(now);
        if (post != null && !old && (l.hour < 0 || now - post.time() <= FRESH_POST)) {
            WeatherPost p = WeatherPost.parse(post.text);
            int cut = p.rest.indexOf('\n');
            l.temp = p.temperature;
            l.words = cut < 0 ? p.rest : p.rest.substring(0, cut);
            l.more = cut < 0 ? "" : p.rest.substring(cut + 1);
            if (!l.words.isEmpty()) l.words = l.words.substring(0, 1).toUpperCase(Locale.ROOT) + l.words.substring(1);
            l.from = post.channel;
            l.at = post.time();
            l.heard = true;
        } else if (l.hour >= 0) {
            int i = l.hour;
            String unit = w.us ? "\u00b0F" : "\u00b0C";
            l.temp = degrees(f.temp[i]) + unit;
            l.words = Forecast.label(f.code[i]);
            if (!Double.isNaN(f.feels[i])) l.more = "Feels like " + degrees(f.feels[i]) + unit;
            if (!Double.isNaN(f.wind[i]))
                l.more += (l.more.isEmpty() ? "Wind " : ", wind ") + Math.round(f.wind[i]) + (w.us ? " mph" : " km/h");
            l.from = w.place;
            l.at = f.at;
        } else if (w.internet) {
            l.empty = f == null ? Empty.WAITING : Empty.OLD_FORECAST;
        } else {
            l.empty = old ? Empty.OLD_POST : Empty.NOTHING_HEARD;
        }
        return l;
    }

    static String degrees(double t) { return Double.isNaN(t) ? "--" : String.valueOf(Math.round(t)); }

    private static MeshData.Post newest(MeshData d, String channel) {
        MeshData.Post best = null;
        for (MeshData.Post p : d.weather.values())
            if ((channel.isEmpty() || channel.equals(p.channel)) && (best == null || p.time() > best.time())
                    && WeatherPost.parse(p.text) != null) best = p;
        return best;
    }
}
