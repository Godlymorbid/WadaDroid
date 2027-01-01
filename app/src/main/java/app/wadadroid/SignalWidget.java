// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;

import java.util.List;
import java.util.Locale;

/** How well the radio hears the nodes that reach it without a repeater. */
public class SignalWidget extends WidgetBase {
    private static final long DAY = 86400000L;

    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_signal; }
    @Override int about() { return R.string.w_signal_about; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        List<MeshData.Node> all = d.bySignal(d.knownAt(System.currentTimeMillis()) - DAY);
        WidgetKit.push(m, id, ListLook.of(c, m, id, WidgetKit.openApp(c, 6), null, c.getString(title()), WidgetKit.asOf(c, d.lastData),
                c.getString(d.key.isEmpty() ? R.string.w_open : R.string.w_no_direct), all.size(), 32, 24, (i, wide) -> {
                    MeshData.Node n = all.get(i);
                    String s = String.format(Locale.getDefault(), "%+.0f dB", n.snr);
                    return ListLook.node(c, n, wide ? WidgetKit.time(c, n.heard) + " \u00b7 " + s : s, ListLook.level(n.snr));
                }));
    }
}
