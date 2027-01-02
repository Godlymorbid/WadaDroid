// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;

import android.graphics.Bitmap;

import app.wadadroid.WidgetLook.Choice;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** How well the radio hears the nodes that reach it without a repeater. */
public class SignalWidget extends WidgetBase {
    @Override int shows() { return MeshData.NODES; }
    @Override int title() { return R.string.w_signal; }
    @Override int about() { return R.string.w_signal_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.ORDER, Choice.KINDS, Choice.SINCE, Choice.COLOR, Choice.BACK}; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        WidgetLook look = WidgetKit.look(c, id);
        Bitmap[] bars = ListLook.bars(c, WidgetKit.colors(c, look)[0]);
        List<MeshData.Node> all = d.bySignal(d.knownAt(System.currentTimeMillis()) - look.sinceMs());
        all.removeIf(n -> !look.wants(n));
        if (look.get(Choice.ORDER) == WidgetLook.WEAKEST) Collections.reverse(all);
        if (look.get(Choice.ORDER) == WidgetLook.NEWEST) all.sort((a, b) -> Long.compare(b.heard, a.heard));
        WidgetKit.push(m, id, ListLook.of(c, m, id, look, d.key.isEmpty() ? WidgetKit.openApp(c, 6) : PageScreen.open(c, PageScreen.Page.SIGNAL, id), WidgetKit.openSetup(c, setup(), id), c.getString(title()), WidgetKit.asOf(c, d.lastData),
                c.getString(d.key.isEmpty() ? R.string.w_open : look.picks() || look.is(Choice.SINCE) ? R.string.w_none_match : R.string.w_no_direct), all.size(), 32, 24, (i, wide) -> {
                    MeshData.Node n = all.get(i);
                    String s = String.format(Locale.getDefault(), "%+.0f dB", n.snr);
                    return ListLook.node(c, n, wide ? WidgetKit.time(c, n.heard) + " \u00b7 " + s : s, bars[ListLook.level(n.snr)]);
                }));
    }
}
