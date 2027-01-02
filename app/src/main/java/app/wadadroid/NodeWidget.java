// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.util.Locale;

/** One node: when it was last heard, how, and where it is. */
public class NodeWidget extends WidgetBase {
    private static final int[] WINDS = {R.string.wind_n, R.string.wind_ne, R.string.wind_e, R.string.wind_se,
            R.string.wind_s, R.string.wind_sw, R.string.wind_w, R.string.wind_nw};

    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_node; }
    @Override int about() { return R.string.w_node_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.UNITS, Choice.COLOR, Choice.BACK}; }
    @Override Class<?> setup() { return PickSetup.class; }
    @Override String[] remembers() { return new String[]{"node ", "node name "}; }

    static String node(Context c, int id) { return WidgetKit.prefs(c).getString("node " + id, ""); }

    static int wind(double bearing) { return WINDS[(int) Math.round(bearing / 45) % 8]; }

    /** How far and which way, or why nobody knows. */
    static String where(Context c, Here here, MeshData.Node n, boolean miles) {
        if (!n.placed()) return c.getString(R.string.w_shares_none);
        if (here.at == null) return "";
        double[] w = Radar.kmAndBearing(here.at[0], here.at[1], n);
        String far = RadarWidget.distance(w[0], miles), wind = c.getString(wind(w[1]));
        return here.since > 0 ? c.getString(R.string.w_from_phone_then, far, wind, WidgetKit.time(c, here.since))
                : c.getString(here.phone ? R.string.w_from_phone : R.string.w_from_radio, far, wind);
    }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        String key = node(c, id);
        WidgetLook look = WidgetKit.look(c, id);
        int color = WidgetKit.colors(c, look)[0];
        MeshData.Node n = d.nodes.get(key);
        String name = key.isEmpty() ? c.getString(title()) : n != null ? MeshData.nameOf(n) : WidgetKit.prefs(c).getString("node name " + id, "");
        String heard = key.isEmpty() ? c.getString(R.string.w_pick_node) : n == null ? c.getString(R.string.w_node_gone)
                : n.heard == 0 ? c.getString(R.string.w_never_heard) : c.getString(R.string.w_heard_at, WidgetKit.time(c, n.heard));
        String how = n == null ? "" : ListLook.way(c, n);
        if (n != null && n.hops == 0 && !Float.isNaN(n.snr)) how += String.format(Locale.getDefault(), ", %+.0f dB", n.snr);
        Here here = Here.of(c, d);
        String way = how, place = n == null ? "" : where(c, here, n, look.miles(RadarWidget.miles()));
        SizeF[] sizes = {new SizeF(100, 40), new SizeF(100, 84 * WidgetKit.textScale(c))};
        WidgetKit.push(m, id, WidgetKit.sized(m, id, sizes, i -> {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.w_node);
            WidgetKit.dress(v, look, color, R.id.name);
            v.setTextViewText(R.id.name, name);
            v.setTextViewText(R.id.state, heard);
            v.setTextViewText(R.id.way, way);
            v.setTextViewText(R.id.place, place);
            v.setViewVisibility(R.id.way, i == 0 || way.isEmpty() ? View.GONE : View.VISIBLE);
            v.setViewVisibility(R.id.place, i == 0 || place.isEmpty() ? View.GONE : View.VISIBLE);
            v.setInt(R.id.state, "setMaxLines", i == 0 ? 1 : 3);
            v.setImageViewResource(R.id.icon, ListLook.icon(n == null ? MeshData.CHAT : n.type));
            v.setOnClickPendingIntent(android.R.id.background, key.isEmpty() || n == null ? WidgetKit.openSetup(c, PickSetup.class, id) : PageScreen.open(c, PageScreen.Page.NODE, id));
            return v;
        }));
    }
}
