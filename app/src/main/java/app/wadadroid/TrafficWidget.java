// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

/** How busy the mesh was: packets heard per hour, over a day or what was chosen. */
public class TrafficWidget extends WidgetBase {
    private static final SizeF[] SIZES = {new SizeF(100, 84), new SizeF(200, 84)};
    private static final long HOUR = 3600000L;

    @Override int shows() { return MeshData.TRAFFIC; }
    @Override int title() { return R.string.w_traffic; }
    @Override int about() { return R.string.w_traffic_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.HOURS, Choice.COLOR, Choice.BACK}; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        long now = System.currentTimeMillis() / HOUR;
        WidgetLook look = WidgetKit.look(c, id);
        int color = WidgetKit.colors(c, look)[0], hours = look.hours();
        int[] bars = new int[hours];
        int sum = 0, most = 0, listened = 0;
        for (int i = 0; i < hours; i++) {
            Integer n = d.traffic.get(now - hours + 1 + i);
            bars[i] = n == null ? -1 : n;
            if (n == null) continue;
            listened++;
            sum += n;
            most = Math.max(most, n);
        }
        int[] size = WidgetKit.size(m, id);
        float density = c.getResources().getDisplayMetrics().density;
        int w = Math.min(900, Math.round(Math.max(100, size[0] - 24) * density)), h = Math.min(500, Math.round(Math.max(30, size[1] - 66) * density));
        boolean none = listened == 0;
        Bitmap b = none ? null : picture(bars, Math.max(1, most), w, h, density, color);
        String count = none ? c.getString(title()) : c.getResources().getQuantityString(R.plurals.w_packets, sum, sum, hours);
        String busiest = most == 0 ? "" : c.getString(R.string.w_busiest, most);
        String words = none ? (d.key.isEmpty() ? c.getString(R.string.w_open) : c.getString(R.string.w_no_traffic, hours))
                : count + ". " + busiest + ". " + c.getResources().getQuantityString(R.plurals.w_listened, listened, listened, hours);
        WidgetKit.push(m, id, WidgetKit.sized(m, id, SIZES, i -> {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.w_traffic);
            WidgetKit.dress(v, look, color, R.id.count);
            v.setTextViewText(R.id.ago, c.getString(R.string.w_hours_ago, hours));
            v.setTextViewText(R.id.count, count);
            v.setTextViewText(R.id.most, i == 0 ? "" : busiest);
            v.setTextViewText(R.id.empty, none ? words : "");
            v.setViewVisibility(R.id.empty, none ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.chart, none ? View.GONE : View.VISIBLE);
            v.setViewVisibility(R.id.axis, none ? View.GONE : View.VISIBLE);
            if (b != null) v.setImageViewBitmap(R.id.chart, b);
            v.setContentDescription(R.id.chart, words);
            v.setOnClickPendingIntent(android.R.id.background, d.key.isEmpty() ? WidgetKit.openApp(c, 10) : PageScreen.open(c, PageScreen.Page.TRAFFIC, id));
            return v;
        }));
    }

    /** -1: nobody listened in that hour, which is not the same as a quiet one. */
    static Bitmap picture(int[] bars, int most, int w, int h, float dp, int color) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float each = w / (float) bars.length, gap = Math.min(2 * dp, each / 3), floor = h - 2 * dp;
        for (int i = 0; i < bars.length; i++) {
            float l = i * each + gap / 2, r = (i + 1) * each - gap / 2;
            if (bars[i] < 0) continue;
            p.setColor(0x669DB5B1);
            g.drawRect(l, floor, r, h, p);   // listened
            if (bars[i] == 0) continue;
            float top = floor - Math.max(2 * dp, (floor - dp) * bars[i] / most), round = Math.min(Math.min(4 * dp, (r - l) / 2), floor - top);
            Path bar = new Path();
            bar.addRoundRect(new RectF(l, top, r, floor), new float[]{round, round, round, round, 0, 0, 0, 0}, Path.Direction.CW);
            p.setColor(color);
            g.drawPath(bar, p);
        }
        return b;
    }
}
