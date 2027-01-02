// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

/** A title, the time, and as many rows as fit: for the widgets that are lists. */
final class ListLook {
    interface Row { RemoteViews build(int i, boolean wide); }

    private static final int[] HEIGHTS = {100, 140, 180, 220, 270, 330, 400}, WIDTHS = {100, 260};
    private ListLook() { }

    /** setup: behind the time. head and each: the height in dp of the title and of a row, at the normal text size. */
    static RemoteViews of(Context c, AppWidgetManager m, int id, WidgetLook look, PendingIntent tap, PendingIntent setup, String title, String asOf, String empty,
                          int rows, int head, int each, Row row) {
        float scale = WidgetKit.textScale(c);
        int color = WidgetKit.colors(c, look)[0];
        SizeF[] sizes = new SizeF[HEIGHTS.length * WIDTHS.length];
        for (int i = 0; i < sizes.length; i++) sizes[i] = new SizeF(i < HEIGHTS.length ? WIDTHS[0] : WIDTHS[1] * scale, HEIGHTS[i % HEIGHTS.length]);
        return WidgetKit.sized(m, id, sizes, k -> {
            boolean wide = k >= HEIGHTS.length;
            int fit = Math.max(1, (int) ((HEIGHTS[k % HEIGHTS.length] - head * scale) / (each * scale)));
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.w_list);
            v.setTextViewText(R.id.name, title);
            v.setTextViewText(R.id.asof, asOf);
            v.setTextViewText(R.id.empty, empty);
            v.setViewVisibility(R.id.empty, rows == 0 ? View.VISIBLE : View.GONE);
            v.removeAllViews(R.id.rows);   // or they pile up
            for (int i = 0; i < Math.min(fit, rows); i++) v.addView(R.id.rows, row.build(i, wide));
            v.setOnClickPendingIntent(android.R.id.background, tap);
            v.setOnClickPendingIntent(R.id.asof, setup);
            WidgetKit.dress(v, look, color, R.id.name);
            return v;
        });
    }

    /** bars: from {@link #bars}, or null. */
    static RemoteViews node(Context c, MeshData.Node n, String value, Bitmap bars) {
        RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.w_node_row);
        r.setImageViewResource(R.id.icon, icon(n.type));
        r.setContentDescription(R.id.icon, c.getString(kind(n.type)));
        r.setTextViewText(R.id.name, MeshData.nameOf(n));
        r.setTextViewText(R.id.value, value);
        r.setViewVisibility(R.id.bars, bars == null ? View.GONE : View.VISIBLE);
        if (bars != null) r.setImageViewBitmap(R.id.bars, bars);
        return r;
    }

    /** One picture per {@link #level}: each row uses the same ones, and Android counts them once. */
    static Bitmap[] bars(Context c, int color) {
        float dp = c.getResources().getDisplayMetrics().density;
        Bitmap[] all = new Bitmap[4];
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int level = 0; level < all.length; level++) {
            all[level] = Bitmap.createBitmap(Math.round(16 * dp), Math.round(14 * dp), Bitmap.Config.ARGB_8888);
            Canvas g = new Canvas(all[level]);
            g.scale(dp, dp);
            for (int i = 0; i < 4; i++) {
                p.setColor(i <= level ? color : 0xFF3A4A48);
                g.drawRect(0.5f + 4 * i, 10 - 3 * i, 3.5f + 4 * i, 14, p);
            }
        }
        return all;
    }

    static int icon(int type) {
        return type == MeshData.REPEATER ? R.drawable.n_repeater : type == MeshData.ROOM ? R.drawable.n_room
                : type == MeshData.SENSOR ? R.drawable.n_sensor : R.drawable.n_chat;
    }

    static int kind(int type) {
        return type == MeshData.REPEATER ? R.string.n_repeater : type == MeshData.ROOM ? R.string.n_room
                : type == MeshData.SENSOR ? R.string.n_sensor : R.string.n_chat;
    }

    /** 0 to 3. LoRa still works well below 0 dB: about -20 is the end of it. */
    static int level(float snr) { return snr >= 5 ? 3 : snr >= -3 ? 2 : snr >= -11 ? 1 : 0; }

    static String way(Context c, MeshData.Node n) {
        return n.hops == MeshData.UNKNOWN ? "" : n.hops == 0 ? c.getString(R.string.w_direct) : c.getResources().getQuantityString(R.plurals.w_hops, n.hops, n.hops);
    }
}
