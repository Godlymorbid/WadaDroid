// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.text.SimpleDateFormat;
import java.time.format.TextStyle;
import java.util.Date;
import java.util.Locale;
import java.util.SimpleTimeZone;

/** The weather: a saved forecast, what a weather station said on the mesh, or both. See {@link WeatherLook}. */
public class WeatherWidget extends WidgetBase {
    private static final String REFRESH = "app.wadadroid.WEATHER_REFRESH", TAPPED = "refresh tapped";
    private static final SizeF[] SIZES = {new SizeF(100, 40), new SizeF(150, 40), new SizeF(100, 84),
            new SizeF(200, 100), new SizeF(200, 200), new SizeF(250, 100), new SizeF(250, 200)};
    private static final int[] LAYOUTS = {R.layout.w_weather_line, R.layout.w_weather_line, R.layout.w_weather_small,
            R.layout.w_weather_large, R.layout.w_weather_large, R.layout.w_weather_large, R.layout.w_weather_large};

    @Override
    public void onReceive(Context c, Intent i) {
        if (REFRESH.equals(i.getAction())) {
            long now = System.currentTimeMillis(), since = now - WidgetKit.prefs(c).getLong(TAPPED, 0);
            if (since >= 0 && since < 60000 || WeatherJob.due(c, 60000).isEmpty()) return;   // at most once a minute
            WidgetKit.prefs(c).edit().putLong(TAPPED, now).apply();
            WeatherJob.request(c, true);
            return;
        }
        super.onReceive(c, i);
    }

    /** Also runs after the phone starts and after an update of the app. */
    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        super.onUpdate(c, m, ids);
        refreshIfOld(c);
    }

    static void refreshIfOld(Context c) { if (!WeatherJob.due(c, WeatherJob.OLD).isEmpty()) WeatherJob.request(c, false); }

    @Override int shows() { return MeshData.WEATHER; }
    @Override int title() { return R.string.w_weather; }
    @Override int about() { return R.string.w_weather_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.BACK}; }
    @Override Class<?> setup() { return WeatherSetup.class; }

    @Override
    public void onDeleted(Context c, int[] ids) {
        super.onDeleted(c, ids);
        Weather.tidy(c, ids);
    }

    @Override
    public void onDisabled(Context c) {
        WeatherJob.cancel(c);
        super.onDisabled(c);
    }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) { WidgetKit.push(m, id, WidgetKit.sized(m, id, SIZES, looks(c, id, d))); }

    /** The largest one, for its page. */
    static RemoteViews page(Context c, int id, MeshData d) { return looks(c, id, d).build(SIZES.length - 1); }

    private static WidgetKit.Builder looks(Context c, int id, MeshData d) {
        long now = System.currentTimeMillis();
        WeatherChoice w = Weather.choice(c, id);
        if (w == null && !d.weather.isEmpty()) {   // not set up, but there is something to show
            w = new WeatherChoice();
            w.heard = true;
        }
        WeatherChoice chosen = w;
        WidgetLook look = WidgetKit.look(c, id);
        Forecast f = w == null || !w.internet ? null : Weather.saved(c, w);
        WeatherLook l = w == null ? null : WeatherLook.of(w, f, d, now);
        boolean none = l == null || l.empty != WeatherLook.Empty.NO;
        String words = l == null ? c.getString(R.string.w_set_up) : none ? c.getString(why(l.empty)) : l.words;
        String asOf = none ? "" : WidgetKit.asOf(c, l.at);
        int icon = none ? 0 : l.heard ? R.drawable.wx_heard : icon(f.code[l.hour], f.light[l.hour]);
        PendingIntent open = Weather.choice(c, id) == null ? WidgetKit.openSetup(c, WeatherSetup.class, id) : PageScreen.open(c, PageScreen.Page.WEATHER, id);
        PendingIntent refresh = PendingIntent.getBroadcast(c, 0, new Intent(c, WeatherWidget.class).setAction(REFRESH)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return i -> {
            RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
            WidgetKit.dress(v, look, 0);
            v.setTextViewText(R.id.temp, none ? "" : l.temp);
            v.setViewVisibility(R.id.temp, none ? View.GONE : View.VISIBLE);
            v.setTextViewText(R.id.words, words);
            v.setTextViewText(R.id.asof, asOf);
            v.setViewVisibility(R.id.asof, none ? View.GONE : View.VISIBLE);
            v.setViewVisibility(R.id.now, none ? View.GONE : View.VISIBLE);
            v.setViewVisibility(R.id.icon, icon == 0 || i == 0 ? View.GONE : View.VISIBLE);   // the narrowest has no room for it
            if (icon != 0) v.setImageViewResource(R.id.icon, icon);
            v.setOnClickPendingIntent(android.R.id.background, open);
            if (i >= 3) large(c, v, chosen, f, l, now, i == 4 || i == 6, i < 5 ? 4 : 5, refresh);
            return v;
        };
    }

    private static void large(Context c, RemoteViews v, WeatherChoice w, Forecast f, WeatherLook l, long now, boolean tall, int cells, PendingIntent refresh) {
        boolean none = l == null || l.empty != WeatherLook.Empty.NO, hours = l != null && l.hour >= 0;
        String from = none ? "" : l.from;
        if (hours) from += (from.isEmpty() ? "" : ", ") + c.getString(l.heard ? R.string.w_forecast_by : R.string.w_by);
        v.setTextViewText(R.id.from, from);
        v.setViewVisibility(R.id.from, tall && !none ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.refresh, w != null && w.internet ? View.VISIBLE : View.GONE);
        v.setOnClickPendingIntent(R.id.refresh, refresh);
        boolean more = !none && !l.more.isEmpty() && (tall || !hours);
        v.setTextViewText(R.id.more, more ? l.more : "");
        v.setInt(R.id.more, "setMaxLines", !tall ? 2 : hours ? 3 : 7);
        v.setViewVisibility(R.id.more, more ? View.VISIBLE : View.GONE);
        v.removeAllViews(R.id.hours);   // or they pile up
        v.removeAllViews(R.id.days);
        v.setViewVisibility(R.id.hours, hours ? View.VISIBLE : View.GONE);
        boolean days = hours && tall && !l.heard;   // what the station said needs the room
        v.setViewVisibility(R.id.days, days ? View.VISIBLE : View.GONE);
        if (!hours) return;
        SimpleDateFormat clock = new SimpleDateFormat(DateFormat.is24HourFormat(c) ? "HH:mm" : "h a", Locale.getDefault());
        clock.setTimeZone(new SimpleTimeZone(f.utcOffset * 1000, "place"));
        for (int k = 1, h = l.hour + 3; k <= cells && h < f.hour.length; k++, h += 3)
            cell(c, v, R.id.hours, clock.format(new Date(f.hour[h] * 1000)), tall ? icon(f.code[h], f.light[h]) : 0, WeatherLook.degrees(f.temp[h]) + "\u00b0");
        if (!days) return;
        for (int k = f.today(now), n = 0; k < f.day.length && n < cells; k++, n++) {
            String t = WeatherLook.degrees(f.high[k]) + "\u00b0 / " + WeatherLook.degrees(f.low[k]) + "\u00b0";
            if (f.dayRain[k] >= 20) t += "\n" + c.getString(Forecast.isSnow(f.dayCode[k]) ? R.string.w_snow : R.string.w_rain, Math.min(100, f.dayRain[k]));
            cell(c, v, R.id.days, f.date(k).getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault()), icon(f.dayCode[k], true), t);
        }
    }

    private static void cell(Context c, RemoteViews v, int row, String top, int icon, String bottom) {
        RemoteViews x = new RemoteViews(c.getPackageName(), R.layout.w_weather_cell);
        x.setTextViewText(R.id.top, top);
        if (icon != 0) x.setImageViewResource(R.id.icon, icon);
        x.setViewVisibility(R.id.icon, icon == 0 ? View.GONE : View.VISIBLE);
        x.setTextViewText(R.id.bottom, bottom);
        v.addView(row, x);
    }

    private static int why(WeatherLook.Empty e) {
        switch (e) {
            case WAITING: return R.string.w_waiting;
            case OLD_FORECAST: return R.string.w_old_forecast;
            case OLD_POST: return R.string.w_old_post;
            default: return R.string.w_no_post;
        }
    }

    private static int icon(int code, boolean day) {
        switch (code) {
            case 0: case 1: return day ? R.drawable.wx_clear_day : R.drawable.wx_clear_night;
            case 2: return day ? R.drawable.wx_partly_day : R.drawable.wx_partly_night;
            case 45: case 48: return R.drawable.wx_fog;
            case 51: case 53: case 55: case 61: case 80: return R.drawable.wx_rain_light;
            case 63: case 81: return R.drawable.wx_rain;
            case 65: case 82: return R.drawable.wx_rain_heavy;
            case 56: case 57: case 66: case 67: return R.drawable.wx_ice;
            case 71: case 73: case 77: case 85: return R.drawable.wx_snow;
            case 75: case 86: return R.drawable.wx_snow_heavy;
            case 95: case 96: case 97: case 99: return R.drawable.wx_storm;
            default: return R.drawable.wx_cloud;
        }
    }
}
