// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;

import java.util.List;

/** The nodes heard last. Needs no positions. */
public class HeardWidget extends WidgetBase {
    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_latest; }
    @Override int about() { return R.string.w_latest_about; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        List<MeshData.Node> all = d.byTime();
        WidgetKit.push(m, id, ListLook.of(c, m, id, WidgetKit.openApp(c, 5), null, c.getString(title()), WidgetKit.asOf(c, d.lastData),
                c.getString(d.key.isEmpty() ? R.string.w_open : R.string.w_nothing_heard), all.size(), 32, 24, (i, wide) -> {
                    MeshData.Node n = all.get(i);
                    String way = wide ? ListLook.way(c, n) : "";
                    return ListLook.node(c, n, (way.isEmpty() ? "" : way + " \u00b7 ") + (wide ? WidgetKit.time(c, n.heard) : WidgetKit.shortTime(c, n.heard)), -1);
                }));
    }
}
