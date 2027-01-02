// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.Log;
import android.util.SizeF;
import android.widget.RemoteViews;

import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/** What the widgets share. */
final class WidgetKit {
    static final String TAG = "Widgets";
    /** In the order in which the app offers them. */
    static final WidgetBase[] ALL = {new RadarWidget(), new MapWidget(), new HeardWidget(), new SignalWidget(), new NodeWidget(),
            new MessagesWidget(), new ChatWidget(), new WeatherWidget(), new StatusWidget(), new BatteryWidget(), new TrafficWidget()};

    interface Builder { RemoteViews build(int layout); }

    private WidgetKit() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("widgets", Context.MODE_PRIVATE); }

    static WidgetLook look(Context c, int id) { return WidgetLook.of(prefs(c).getAll(), id); }

    /** The main color, that of a node heard lately, and that of an older one. */
    static int[] colors(Context c, WidgetLook l) {
        int[] k = RadarScene.colors(c, RadarLook.of(Collections.singletonMap(RadarLook.Choice.COLOR.name(), l.get(WidgetLook.Choice.COLOR))));
        return new int[]{0xFF000000 | k[0], 0xFF000000 | k[1], 0xFF000000 | k[2]};
    }

    /** The background, and the main color for these texts. */
    static void dress(RemoteViews v, WidgetLook l, int color, int... texts) {
        int b = l.get(WidgetLook.Choice.BACK);
        v.setInt(android.R.id.background, "setBackgroundResource", b == WidgetLook.NONE ? R.drawable.widget_bg_none : b == WidgetLook.HALF ? R.drawable.widget_bg_half : R.drawable.widget_bg);
        for (int t : texts) v.setTextColor(t, color);
    }

    static int[] ids(Context c, Class<?> kind) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);   // null on the few devices without widgets
        return m == null ? new int[0] : m.getAppWidgetIds(new ComponentName(c, kind));
    }

    private static final long SURE = 60000;
    private static volatile long asked = -SURE;
    private static volatile boolean some;

    /**
     * Is one of our widgets on the home screen? Remembered for a minute: this is asked for every packet the
     * radio hears, and Android has to be asked once per kind.
     */
    static boolean any(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (now - asked < SURE) return some;
        boolean found = false;
        for (WidgetBase w : ALL) if (ids(c, w.getClass()).length > 0) { found = true; break; }
        some = found;
        asked = now;
        return found;
    }

    /** One was added or removed. */
    static void counted() { asked = -SURE; }

    /** Opens the setup of one widget. CLEAR_TASK: or Android brings back a setup screen left open for another one. */
    static Intent setup(Context c, Class<?> screen, int id) {
        return new Intent(c, screen).setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    static PendingIntent openSetup(Context c, Class<?> screen, int id) {
        return PendingIntent.getActivity(c, id, setup(c, screen, id), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** The user's own text size: more of it means fewer rows. */
    static float textScale(Context c) { return Math.max(1, c.getResources().getConfiguration().fontScale); }

    /** Width and height in dp as the widget is now, upright; 0 if the launcher did not say. */
    static int[] size(AppWidgetManager m, int id) {
        Bundle o = m.getAppWidgetOptions(id);
        return new int[]{o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)};
    }

    /** One layout per size, smallest first: number i needs at least sizes[i], in dp. */
    static RemoteViews sized(AppWidgetManager m, int id, SizeF[] sizes, Builder b) {
        if (Build.VERSION.SDK_INT >= 31) {
            Map<SizeF, RemoteViews> map = new LinkedHashMap<>();
            for (int i = 0; i < sizes.length; i++) map.put(sizes[i], b.build(i));
            return new RemoteViews(map);   // the launcher picks, also during a resize
        }
        Bundle o = m.getAppWidgetOptions(id);
        int upright = pick(sizes, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT));
        int sideways = pick(sizes, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT));
        return upright == sideways ? b.build(upright) : new RemoteViews(b.build(sideways), b.build(upright));
    }

    private static int pick(SizeF[] sizes, int w, int h) {
        int best = 0;
        float area = -1;
        for (int i = 0; i < sizes.length; i++) {
            float a = sizes[i].getWidth() * sizes[i].getHeight();
            if (sizes[i].getWidth() <= w + 1 && sizes[i].getHeight() <= h + 1 && a > area) { best = i; area = a; }
        }
        return best;
    }

    /** The side in dp of the largest square that fits, upright or sideways; 0 if the launcher did not say. */
    static int square(AppWidgetManager m, int id) {
        Bundle o = m.getAppWidgetOptions(id);
        return Math.max(Math.min(o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)),
                Math.min(o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)));
    }

    /** False when Android refused it, as it does with too large a picture. */
    static boolean push(AppWidgetManager m, int id, RemoteViews v) {
        try { m.updateAppWidget(id, v); return true; }
        catch (RuntimeException e) { Log.w(TAG, "update " + id, e); return false; }
    }

    /** Each kind of widget has its own request number: Android does not look at extras to tell them apart. */
    static PendingIntent openApp(Context c, int request) {
        return PendingIntent.getActivity(c, request, new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** "14:32"; with the day if that is not today, or the date after a week. */
    static String time(Context c, long t) {
        long now = System.currentTimeMillis();
        String clock = DateFormat.getTimeFormat(c).format(new Date(t));
        return sameDay(t, now) ? clock : day(c, t, now) + " " + clock;
    }

    /** Where there is little room: the time, or else only the day. */
    static String shortTime(Context c, long t) {
        long now = System.currentTimeMillis();
        return sameDay(t, now) ? time(c, t) : day(c, t, now);
    }

    private static String day(Context c, long t, long now) {
        return DateUtils.formatDateTime(c, t, DateUtils.FORMAT_ABBREV_ALL
                | (Math.abs(now - t) < 6 * DateUtils.DAY_IN_MILLIS ? DateUtils.FORMAT_SHOW_WEEKDAY : DateUtils.FORMAT_SHOW_DATE));
    }

    private static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a);
        y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    static String asOf(Context c, long t) { return t == 0 ? "" : c.getString(R.string.w_as_of, time(c, t)); }
}
