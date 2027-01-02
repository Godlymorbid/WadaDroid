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

import app.wadadroid.WidgetLook.Choice;

import java.util.Arrays;
import java.util.Locale;

/** The nodes around the radio, north up. */
public class RadarWidget extends WidgetBase {
    private static final SizeF[] SIZES = {new SizeF(100, 100), new SizeF(200, 100), new SizeF(140, 200)};
    private static final int[] LAYOUTS = {R.layout.w_radar_small, R.layout.w_radar_wide, R.layout.w_radar_tall};

    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_radar; }
    @Override int about() { return R.string.w_radar_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.KINDS, Choice.HEARD, Choice.LINES, Choice.RANGE, Choice.UNITS, Choice.COLOR, Choice.BACK}; }

    /** The lines follow the traffic, if somebody wants them. */
    @Override
    boolean wants(Context c, int what) {
        if (super.wants(c, what)) return true;
        if ((what & MeshData.TRAFFIC) != 0) for (int id : WidgetKit.ids(c, getClass())) if (WidgetKit.look(c, id).linesMs() > 0) return true;
        return false;
    }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        Resources res = c.getResources();
        Here here = Here.of(c, d);
        WidgetLook look = WidgetKit.look(c, id);
        int[] colors = WidgetKit.colors(c, look);
        boolean miles = look.miles(miles());
        Radar r = Radar.of(d, System.currentTimeMillis(), here.at, look, look.rangeKm(miles()));
        boolean none = d.key.isEmpty(), blank = r.dots.isEmpty();   // empty rings say nothing: names do
        String count = none ? c.getString(R.string.w_radar) + "\n" + c.getString(R.string.w_open) : res.getQuantityString(R.plurals.w_nodes, r.nodes, r.nodes);
        String asOf = WidgetKit.asOf(c, d.lastData);
        String why = none ? "" : r.nodes == 0 ? look.picks() && !d.nodes.isEmpty() ? c.getString(R.string.w_none_match) : "" : !r.here ? c.getString(r.unplaced < r.nodes ? R.string.w_no_position : R.string.w_none_placed)
                : blank ? c.getString(R.string.w_none_placed) : here.since > 0 ? c.getString(R.string.w_around_phone_then, WidgetKit.time(c, here.since))
                : here.phone ? c.getString(R.string.w_around_phone) : "";
        String near = none ? "" : blank ? latest(c, d, look) : nearest(r, miles);
        String more = none || blank ? "" : r.unplaced > 0 ? c.getString(R.string.w_unplaced, r.unplaced) : "";
        String ring = r.dots.isEmpty() ? "" : r.far == 0 ? c.getString(R.string.w_ring, distance(r.reach(), miles))
                : c.getString(R.string.w_ring_far, distance(r.reach(), miles), r.far);
        StringBuilder said = new StringBuilder(none ? "" : c.getString(R.string.w_radar) + ". ").append(count);
        for (String s : new String[]{near.isEmpty() || blank ? near : c.getString(R.string.w_nearest, near.replace("\n", ", ")), why, more, ring, asOf})
            if (!s.isEmpty()) said.append(". ").append(s);

        int dp = WidgetKit.square(m, id);
        float density = res.getDisplayMetrics().density;
        int px = Math.max(240, Math.min(720, Math.round((dp > 0 ? dp : 220) * density)));
        float line = px / (float) (dp > 0 ? dp : 220);   // one dp once it is on the screen
        for (int size = px; ; size /= 2) {
            Bitmap b = size < 100 || blank ? null : picture(r, size, line * size / px, colors, look);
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
                WidgetKit.dress(w, look, colors[0]);
                if (i > 0) w.setTextColor(R.id.count, colors[0]);   // in the smallest it lies on the picture
                w.setOnClickPendingIntent(android.R.id.background, d.key.isEmpty() ? WidgetKit.openApp(c, 1) : PageScreen.open(c, PageScreen.Page.RADAR, id));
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
    private static String latest(Context c, MeshData d, WidgetLook look) {
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (MeshData.Node x : d.byTime())
            if (look.wants(x) && d.knownAt(System.currentTimeMillis()) - x.heard <= look.heardMs() && n++ < 6) s.append(n > 1 ? "\n" : "").append(BidiFormatter.getInstance().unicodeWrap(MeshData.nameOf(x))).append("  ").append(WidgetKit.time(c, x.heard));
        return s.toString();
    }

    /** The three nearest: "Hilltop 1.2 km". */
    private static String nearest(Radar r, boolean miles) {
        String[] s = new String[Math.min(3, r.dots.size())];
        for (int i = 0; i < s.length; i++)
            s[i] = BidiFormatter.getInstance().unicodeWrap(r.dots.get(i).name) + " " + distance(r.dots.get(i).km, miles);
        return join(s);
    }

    /** What this country uses. */
    static boolean miles() { return Arrays.asList("US", "GB", "LR", "MM").contains(Locale.getDefault().getCountry()); }

    static String distance(double km, boolean miles) {
        double v = miles ? km / 1.609344 : km;
        return String.format(Locale.getDefault(), v < 10 ? "%.1f %s" : "%.0f %s", v, miles ? "mi" : "km");
    }

    /** No words in here: they would not grow with the user's text size or be read aloud. */
    private static Bitmap picture(Radar r, int px, float dp, int[] colors, WidgetLook look) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float mid = px / 2f, reach = mid - 6 * dp;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1, dp));
        p.setColor(0x66000000 | colors[0] & 0xFFFFFF);
        for (int k = 1; k <= 3; k++) g.drawCircle(mid, mid, reach * k / 3, p);
        g.drawLine(mid - reach, mid, mid + reach, mid, p);
        g.drawLine(mid, mid - reach, mid, mid + reach, p);
        p.setStrokeWidth(2 * dp);
        for (Radar.Link l : r.links(System.currentTimeMillis(), look.linesMs(), true)) {
            float[] a = at(l.a, r, mid, reach), b2 = at(l.b, r, mid, reach);
            p.setColor(Math.round(255 * (0.15f + 0.6f * l.left)) << 24 | colors[0] & 0xFFFFFF);
            g.drawLine(a[0], a[1], b2[0], b2[1], p);
        }
        p.setColor(colors[0]);   // north
        p.setStrokeWidth(3 * dp);
        g.drawLine(mid, mid - reach - 4 * dp, mid, mid - reach + 4 * dp, p);
        p.setStyle(Paint.Style.FILL);
        g.drawCircle(mid, mid, 3 * dp, p);
        p.setStrokeWidth(1.5f * dp);
        for (int i = r.dots.size() - 1; i >= 0; i--) {
            Radar.Dot n = r.dots.get(i);
            float[] at = at(n, r, mid, reach);
            p.setStyle(n.fresh ? Paint.Style.FILL : Paint.Style.STROKE);   // the shape tells it too, not only the color
            p.setColor(n.fresh ? colors[1] : colors[2]);
            g.drawCircle(at[0], at[1], (n.fresh ? 4 : 3.5f) * dp, p);
        }
        return b;
    }

    /** null: the middle. */
    private static float[] at(Radar.Dot n, Radar r, float mid, float reach) {
        if (n == null) return new float[]{mid, mid};
        double a = Math.toRadians(n.bearing), q = Radar.radius(n.km, r.reach()) * reach;
        return new float[]{(float) (mid + Math.sin(a) * q), (float) (mid - Math.cos(a) * q)};
    }
}
