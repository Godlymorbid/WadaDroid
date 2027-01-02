// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;

import app.wadadroid.WidgetLook.Choice;

import java.util.List;

/** The nodes heard last. Needs no positions. */
public class HeardWidget extends WidgetBase {
    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_latest; }
    @Override int about() { return R.string.w_latest_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.KINDS, Choice.DIRECT, Choice.FAR, Choice.UNITS, Choice.COLOR, Choice.BACK}; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        WidgetLook look = WidgetKit.look(c, id);
        List<MeshData.Node> all = d.byTime();
        all.removeIf(n -> !look.wants(n) || look.is(Choice.DIRECT) && n.hops != 0);
        Here here = Here.of(c, d);
        WidgetKit.push(m, id, ListLook.of(c, m, id, look, d.key.isEmpty() ? WidgetKit.openApp(c, 5) : PageScreen.open(c, PageScreen.Page.HEARD, id), WidgetKit.openSetup(c, setup(), id), c.getString(title()), WidgetKit.asOf(c, d.lastData),
                c.getString(d.key.isEmpty() ? R.string.w_open : look.picks() && !d.byTime().isEmpty() ? R.string.w_none_match : R.string.w_nothing_heard), all.size(), 32, 24, (i, wide) -> {
                    MeshData.Node n = all.get(i);
                    boolean far = look.is(Choice.FAR);
                    String way = far ? n.placed() && here.at != null ? RadarWidget.distance(Radar.kmAndBearing(here.at[0], here.at[1], n)[0], look.miles(RadarWidget.miles())) : "" : wide ? ListLook.way(c, n) : "";
                    return ListLook.node(c, n, (way.isEmpty() ? "" : way + " \u00b7 ") + (wide ? WidgetKit.time(c, n.heard) : WidgetKit.shortTime(c, n.heard)), null);
                }));
    }
}
