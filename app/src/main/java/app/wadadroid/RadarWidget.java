// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.BidiFormatter;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Arrays;
import java.util.Locale;

/** The nodes around the radio, north up. */
public class RadarWidget extends WidgetBase {
    private static final SizeF[] SIZES = {new SizeF(100, 100), new SizeF(200, 100), new SizeF(140, 200)};
    private static final int[] LAYOUTS = {R.layout.w_radar_small, R.layout.w_radar_wide, R.layout.w_radar_tall};

    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_radar; }
    @Override int about() { return R.string.w_radar_about; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        Resources res = c.getResources();
        Here here = Here.of(c, d);
        Radar r = Radar.of(d, System.currentTimeMillis(), here.at);
        boolean none = d.key.isEmpty(), blank = r.dots.isEmpty();   // empty rings say nothing: names do
        String count = none ? c.getString(R.string.w_radar) + "\n" + c.getString(R.string.w_open) : res.getQuantityString(R.plurals.w_nodes, r.nodes, r.nodes);
        String asOf = WidgetKit.asOf(c, d.lastData);
        String why = none || r.nodes == 0 ? "" : !r.here ? c.getString(r.unplaced < r.nodes ? R.string.w_no_position : R.string.w_none_placed)
                : blank ? c.getString(R.string.w_none_placed) : here.since > 0 ? c.getString(R.string.w_around_phone_then, WidgetKit.time(c, here.since))
                : here.phone ? c.getString(R.string.w_around_phone) : "";
        String near = none ? "" : blank ? latest(c, d) : nearest(r);
        String more = none || blank ? "" : r.unplaced > 0 ? c.getString(R.string.w_unplaced, r.unplaced) : "";
        String ring = r.dots.isEmpty() ? "" : r.far == 0 ? c.getString(R.string.w_ring, distance(r.reach()))
                : c.getString(R.string.w_ring_far, distance(r.reach()), r.far);
        StringBuilder said = new StringBuilder(none ? "" : c.getString(R.string.w_radar) + ". ").append(count);
        for (String s : new String[]{near.isEmpty() || blank ? near : c.getString(R.string.w_nearest, near.replace("\n", ", ")), why, more, ring, asOf})
            if (!s.isEmpty()) said.append(". ").append(s);

        int dp = WidgetKit.square(m, id);
        float density = res.getDisplayMetrics().density;
        int px = Math.max(240, Math.min(720, Math.round((dp > 0 ? dp : 220) * density)));
        float line = px / (float) (dp > 0 ? dp : 220);   // one dp once it is on the screen
        for (int size = px; ; size /= 2) {
            Bitmap b = size < 100 || blank ? null : picture(r, size, line * size / px);
            RemoteViews v = WidgetKit.sized(m, id, SIZES, i -> {
                RemoteViews w = new RemoteViews(c.getPackageName(), LAYOUTS[i]);
                if (b != null) w.setImageViewBitmap(R.id.radar, b);   // one picture for all sizes: Android counts it once
                w.setContentDescription(R.id.radar, said);
                w.setTextViewText(R.id.count, count);
                w.setViewVisibility(R.id.radar, blank ? View.GONE : View.VISIBLE);   // the words need its room
                w.setInt(R.id.count, "setMaxLines", none ? 5 : 1);
                if (i == 0) w.setTextViewText(R.id.nearest, blank ? join(why, near) : "");
                if (i == 0) w.setTextViewText(R.id.more, blank ? "" : join(r.unplaced > 0 ? c.getString(R.string.w_unplaced_short, r.unplaced) : "", why));
                w.setTextViewText(R.id.asof, asOf);
                if (i > 0) w.setTextViewText(R.id.nearest, blank ? join(why, near) : join(near, why, more, i == 1 ? "" : ring));
                w.setOnClickPendingIntent(android.R.id.background, WidgetKit.openApp(c, 1));
                return w;
            });
            if (WidgetKit.push(m, id, v) || b == null) return;   // too large for this screen: try half
        }
    }

    private static String join(String... lines) {
        StringBuilder s = new StringBuilder();
        for (String l : lines) if (!l.isEmpty()) s.append(s.length() > 0 ? "\n" : "").append(l);
        return s.toString();
    }

    /** The ones heard last, where no place is known. */
    private static String latest(Context c, MeshData d) {
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (MeshData.Node x : d.byTime())
            if (n++ < 6) s.append(n > 1 ? "\n" : "").append(BidiFormatter.getInstance().unicodeWrap(MeshData.nameOf(x))).append("  ").append(WidgetKit.time(c, x.heard));
        return s.toString();
    }

    /** The three nearest: "Hilltop 1.2 km". */
    private static String nearest(Radar r) {
        String[] s = new String[Math.min(3, r.dots.size())];
        for (int i = 0; i < s.length; i++)
            s[i] = BidiFormatter.getInstance().unicodeWrap(r.dots.get(i).name) + " " + distance(r.dots.get(i).km);
        return join(s);
    }

    static String distance(double km) {
        boolean miles = Arrays.asList("US", "GB", "LR", "MM").contains(Locale.getDefault().getCountry());
        double v = miles ? km / 1.609344 : km;
        return String.format(Locale.getDefault(), v < 10 ? "%.1f %s" : "%.0f %s", v, miles ? "mi" : "km");
    }

    /** No words in here: they would not grow with the user's text size or be read aloud. */
    private static Bitmap picture(Radar r, int px, float dp) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float mid = px / 2f, reach = mid - 6 * dp;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1, dp));
        p.setColor(0x6619D6C2);
        for (int k = 1; k <= 3; k++) g.drawCircle(mid, mid, reach * k / 3, p);
        g.drawLine(mid - reach, mid, mid + reach, mid, p);
        g.drawLine(mid, mid - reach, mid, mid + reach, p);
        p.setColor(0xFF19D6C2);   // north
        p.setStrokeWidth(3 * dp);
        g.drawLine(mid, mid - reach - 4 * dp, mid, mid - reach + 4 * dp, p);
        p.setStyle(Paint.Style.FILL);
        g.drawCircle(mid, mid, 3 * dp, p);
        p.setStrokeWidth(1.5f * dp);
        for (int i = r.dots.size() - 1; i >= 0; i--) {
            Radar.Dot n = r.dots.get(i);
            double a = Math.toRadians(n.bearing), q = Radar.radius(n.km, r.reach()) * reach;
            p.setStyle(n.fresh ? Paint.Style.FILL : Paint.Style.STROKE);   // the shape tells it too, not only the color
            p.setColor(n.fresh ? 0xFFFFC857 : 0xFF9DB5B1);
            g.drawCircle((float) (mid + Math.sin(a) * q), (float) (mid - Math.cos(a) * q), (n.fresh ? 4 : 3.5f) * dp, p);
        }
        return b;
    }
}
