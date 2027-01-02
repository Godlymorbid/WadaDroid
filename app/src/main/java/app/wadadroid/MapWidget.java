// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The nodes on a street map, from the map pieces that are on this phone. It spans the whole mesh, which is
 * seldom what was looked at in the app, so it gets the pieces it lacks itself: only while the app is open.
 */
public class MapWidget extends WidgetBase {
    private static final SizeF[] SIZES = {new SizeF(100, 100)};
    private static final int MOST = 600000;   // pixels: Android refuses a picture that is much larger than the screen

    private static final long AGAIN = 600000;   // a piece that the server does not give

    private static Maps maps;
    private static volatile LocalSite online;                            // the way to the internet while the app is in sight
    private static final Map<String, Long> tried = new HashMap<>();      // the store's thread only, like all drawing
    private static boolean fetching;
    private static Bitmap ground;                                        // the last map without its nodes, which change far more often
    private static String groundIs = "";

    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_map; }
    @Override int about() { return R.string.w_map_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.KINDS, Choice.HEARD, Choice.LINES, Choice.RANGE, Choice.UNITS, Choice.COLOR}; }

    /** The lines follow the traffic, if somebody wants them. */
    @Override
    boolean wants(Context c, int what) {
        if (super.wants(c, what)) return true;
        if ((what & MeshData.TRAFFIC) != 0) for (int id : WidgetKit.ids(c, getClass())) if (WidgetKit.look(c, id).linesMs() > 0) return true;
        return false;
    }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        Here here = Here.of(c, d);
        double[] from = here.at != null ? here.at : middle(d);
        WidgetLook look = WidgetKit.look(c, id);
        int[] colors = WidgetKit.colors(c, look);
        Radar r = Radar.of(d, System.currentTimeMillis(), from, look, look.rangeKm(RadarWidget.miles()));
        int shown = look.is(Choice.RANGE) ? r.dots.size() - r.far : r.dots.size();   // the others lie outside
        int[] size = WidgetKit.size(m, id);
        if (size[0] <= 0 || size[1] <= 0) size = new int[]{220, 220};
        float density = c.getResources().getDisplayMetrics().density;
        float scale = (float) Math.min(density, Math.sqrt(MOST / (double) (size[0] * size[1])));
        int w = Math.max(1, Math.round(size[0] * scale)), h = Math.max(1, Math.round(size[1] * scale));
        boolean none = d.key.isEmpty() || from == null;
        boolean[] map = {false};
        List<String> missing = new ArrayList<>();
        Bitmap b = none ? null : picture(c, r, from, here, w, h, scale, map, missing, colors, look);
        fetch(c, missing);
        String count = none ? "" : c.getResources().getQuantityString(R.plurals.w_nodes, shown, shown);
        String words = d.key.isEmpty() ? c.getString(R.string.w_open) : none ? c.getString(R.string.w_none_placed) : map[0] ? "" : c.getString(R.string.w_no_map);
        WidgetKit.push(m, id, WidgetKit.sized(m, id, SIZES, i -> {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.w_map);
            if (b != null) v.setImageViewBitmap(R.id.map, b);
            v.setViewVisibility(R.id.map, none ? View.GONE : View.VISIBLE);
            v.setContentDescription(R.id.map, c.getString(title()) + ". " + count);
            v.setTextViewText(R.id.count, count.isEmpty() ? "" : count + " \u00b7 " + WidgetKit.time(c, d.lastData));
            v.setViewVisibility(R.id.count, none ? View.GONE : View.VISIBLE);
            v.setTextViewText(R.id.empty, words);
            v.setViewVisibility(R.id.empty, words.isEmpty() ? View.GONE : View.VISIBLE);
            v.setViewVisibility(R.id.credit, map[0] ? View.VISIBLE : View.GONE);
            WidgetKit.dress(v, look, colors[0]);
            v.setOnClickPendingIntent(android.R.id.background, MainActivity.toMap(c));
            return v;
        }));
    }

    /** The app is in sight, or (null) no longer. */
    static void online(LocalSite site) { online = site; }

    private static void fetch(Context c, List<String> missing) {
        LocalSite site = online;
        long now = SystemClock.elapsedRealtime();
        missing.removeIf(n -> tried.containsKey(n) && now - tried.get(n) < AGAIN);
        if (site == null || missing.isEmpty() || fetching) return;
        fetching = true;
        new Thread(() -> {
            boolean got = false;
            List<String> refused = new ArrayList<>();
            for (String n : missing) {
                if (online == null) break;   // the app was left
                int how = site.fetchTile(n);
                if (how == LocalSite.NO_INTERNET) break;
                if (how == LocalSite.GOT) got = true; else refused.add(n);
            }
            boolean redraw = got;
            MeshStore.get(c).work(() -> {
                fetching = false;
                for (String n : refused) tried.put(n, SystemClock.elapsedRealtime());
                if (redraw) drawAll(c, new MapWidget(), MeshStore.get(c).latest());
            });
        }, "map widget").start();
    }

    /** In the middle of the nodes, where neither the radio nor the phone has a position. */
    static double[] middle(MeshData d) {
        double[] lat = d.nodes.values().stream().filter(MeshData.Node::placed).mapToDouble(n -> n.lat / 1e6).sorted().toArray();
        double[] lon = d.nodes.values().stream().filter(MeshData.Node::placed).mapToDouble(n -> n.lon / 1e6).sorted().toArray();
        return lat.length == 0 ? null : new double[]{lat[lat.length / 2], lon[lon.length / 2]};
    }

    private static Bitmap picture(Context c, Radar r, double[] from, Here here, int w, int h, float dp, boolean[] map, List<String> missing, int[] colors, WidgetLook look) {
        MapLook at = MapLook.of(from[0], from[1], r.reach() > 0 ? r.reach() : 5, w, h, Math.max(160, 160 * dp / 1.5));
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        g.drawColor(0xFF000400);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        int side = 1 << at.zoom;
        String is = at.zoom + " " + at.left + " " + at.top + " " + w + " " + h;
        boolean same = is.equals(groundIs);
        if (same) { g.drawBitmap(ground, 0, 0, null); map[0] = true; }
        else for (int x = (int) Math.floor(at.left / at.tile); x * at.tile < at.left + w; x++)
            for (int y = Math.max(0, (int) Math.floor(at.top / at.tile)); y < side && y * at.tile < at.top + h; y++) {
                RectF to = new RectF((float) (x * at.tile - at.left), (float) (y * at.tile - at.top),
                        (float) ((x + 1) * at.tile - at.left), (float) ((y + 1) * at.tile - at.top));
                map[0] |= tile(c, g, p, at.zoom, Math.floorMod(x, side), y, to, missing);
            }
        if (!same && map[0] && missing.isEmpty()) { ground = b.copy(Bitmap.Config.ARGB_8888, false); groundIs = is; }
        if (map[0]) g.drawColor(0x59000400);   // so that the nodes stand out
        p.setStyle(Paint.Style.STROKE);
        for (Radar.Link l : r.links(System.currentTimeMillis(), look.linesMs(), here.at != null)) {
            float ax = l.a == null ? w / 2f : (float) at.px(l.a.lon), ay = l.a == null ? h / 2f : (float) at.py(l.a.lat);
            float bx = l.b == null ? w / 2f : (float) at.px(l.b.lon), by = l.b == null ? h / 2f : (float) at.py(l.b.lat);
            int alpha = Math.round(255 * (0.3f + 0.7f * l.left)) << 24;
            p.setStrokeWidth(5 * dp);
            p.setColor(alpha | 0x000400);   // an edge, so that it shows on any map
            g.drawLine(ax, ay, bx, by, p);
            p.setStrokeWidth(2.5f * dp);
            p.setColor(alpha | colors[0] & 0xFFFFFF);
            g.drawLine(ax, ay, bx, by, p);
        }
        for (int i = r.dots.size() - 1; i >= 0; i--) {
            Radar.Dot n = r.dots.get(i);
            float x = (float) at.px(n.lon), y = (float) at.py(n.lat);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF000400);
            g.drawCircle(x, y, 7 * dp, p);
            p.setStyle(n.fresh ? Paint.Style.FILL : Paint.Style.STROKE);   // the shape tells it too, as on the radar
            p.setStrokeWidth(2 * dp);
            p.setColor(n.fresh ? colors[1] : 0xFFE8F4F2);
            g.drawCircle(x, y, (n.fresh ? 5 : 4) * dp, p);
        }
        if (here.at != null) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF000400);
            g.drawCircle(w / 2f, h / 2f, 8 * dp, p);
            p.setColor(colors[0]);
            g.drawCircle(w / 2f, h / 2f, 6 * dp, p);
        }
        return b;
    }

    /** The tile, or the part of a coarser one. */
    private static boolean tile(Context c, Canvas g, Paint p, int z, int x, int y, RectF to, List<String> missing) {
        for (int up = 0; up <= 4 && z - up >= 0; up++) {
            byte[] j = bytes(c, (z - up) + "/" + (x >> up) + "/" + (y >> up) + ".jpg");
            Bitmap b = j == null ? null : BitmapFactory.decodeByteArray(j, 0, j.length);
            if (b == null) {
                if (up == 0) missing.add(z + "/" + x + "/" + y + ".jpg");
                continue;
            }
            int part = Math.max(1, b.getWidth() >> up), at = (1 << up) - 1, l = (x & at) * part, t = (y & at) * part;
            g.drawBitmap(b, new Rect(l, t, l + part, t + part), to, p);
            b.recycle();
            return true;
        }
        return false;
    }

    private static byte[] bytes(Context c, String name) {
        synchronized (MapWidget.class) {
            File dir = new File(c.getFilesDir(), "maps");
            if (maps == null) maps = new Maps(dir);
            return new LocalSite(c.getAssets(), new Saved(new File(c.getFilesDir(), "saved"), 200L << 20), maps, null).tile(name);
        }
    }

    /** The user added or removed a map file. */
    static void mapsChanged(Context c) {
        synchronized (MapWidget.class) { maps = null; }
        MeshStore.get(c).work(() -> { ground = null; groundIs = ""; });
    }
}
