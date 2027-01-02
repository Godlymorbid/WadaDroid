// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.util.Locale;

/** The radio's battery, and how it went over the last days. */
public class BatteryWidget extends WidgetBase {
    private static final SizeF[] SIZES = {new SizeF(40, 40), new SizeF(100, 40), new SizeF(100, 84)};
    private static final long DAY = 86400000L, GAP = 6 * 3600000L;

    @Override int shows() { return MeshData.STATUS; }
    @Override int title() { return R.string.w_power; }
    @Override int about() { return R.string.w_power_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.DAYS, Choice.VOLTS, Choice.COLOR, Choice.BACK}; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        int percent = d.batteryPercent();
        boolean none = percent < 0;
        WidgetLook look = WidgetKit.look(c, id);
        int color = WidgetKit.colors(c, look)[0], days = look.days();
        boolean inVolts = look.is(Choice.VOLTS);
        String volts = none ? "" : String.format(Locale.getDefault(), "%.2f V", d.millivolts / 1000.0);
        String words = d.key.isEmpty() ? c.getString(R.string.w_open_short) : none ? c.getString(R.string.w_no_battery) : (inVolts ? percent + "%" : volts) + " \u00b7 " + WidgetKit.time(c, d.batteryAt);
        int[] size = WidgetKit.size(m, id);
        float density = c.getResources().getDisplayMetrics().density;
        int w = Math.min(900, Math.round(Math.max(100, size[0] - 24) * density)), h = Math.min(400, Math.round(Math.max(30, size[1] - 74) * density));
        long end = d.battery.isEmpty() ? 0 : d.battery.get(d.battery.size() - 1)[0];
        boolean chart = d.battery.stream().filter(r -> end - r[0] <= days * DAY).count() >= 3;
        Bitmap b = chart ? picture(d, w, h, density, color, days * DAY) : null;
        WidgetKit.push(m, id, WidgetKit.sized(m, id, SIZES, i -> {
            RemoteViews v = new RemoteViews(c.getPackageName(), i == 0 ? R.layout.w_battery_tiny : R.layout.w_battery);
            WidgetKit.dress(v, look, color);
            v.setInt(R.id.icon, "setColorFilter", color);
            v.setTextViewText(R.id.percent, none ? "--" : !inVolts ? percent + "%" : i > 0 ? volts : String.format(Locale.getDefault(), "%.1f V", d.millivolts / 1000.0));
            v.setTextViewText(R.id.days, days == 1 ? c.getString(R.string.w_last_day) : c.getString(R.string.w_last_days, days));
            v.setContentDescription(android.R.id.background, c.getString(title()) + ". " + (none ? words : (inVolts ? volts : percent + "%") + ", " + words));
            if (i > 0) {
                v.setTextViewText(R.id.words, words);
                v.setViewVisibility(R.id.chart, i == 2 && chart ? View.VISIBLE : View.GONE);
                v.setViewVisibility(R.id.days, i == 2 && chart ? View.VISIBLE : View.GONE);
                if (i == 2 && chart) v.setImageViewBitmap(R.id.chart, b);
            }
            v.setOnClickPendingIntent(android.R.id.background, d.key.isEmpty() ? WidgetKit.openApp(c, 9) : PageScreen.open(c, PageScreen.Page.BATTERY, id));
            return v;
        }));
    }

    /** From empty to full. A stretch without readings stays open. */
    static Bitmap picture(MeshData d, int w, int h, float dp, int color, long wide) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float pad = 4 * dp;
        p.setColor(0x339DB5B1);
        p.setStrokeWidth(Math.max(1, dp));
        g.drawLine(0, h - pad, w, h - pad, p);
        long end = d.battery.get(d.battery.size() - 1)[0], was = 0;
        Path line = new Path();
        float x = 0, y = 0;
        for (long[] r : d.battery) {
            if (end - r[0] > wide || r[0] > end) continue;
            x = pad + (w - 2 * pad) * (1 - (end - r[0]) / (float) wide);
            y = h - pad - (h - 2 * pad) * Math.max(0, Math.min(1, (r[1] - 3000) / 1200f));
            if (was == 0 || r[0] - was > GAP) { line.moveTo(x, y); line.lineTo(x + 0.1f, y); } else line.lineTo(x, y);
            was = r[0];
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dp);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        g.drawPath(line, p);
        p.setStyle(Paint.Style.FILL);
        g.drawCircle(x, y, 4 * dp, p);   // now
        return b;
    }
}
