// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.util.SizeF;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.util.Locale;

/** The radio: when it was last heard from, its battery, how many nodes it hears. */
public class StatusWidget extends WidgetBase {
    private static final SizeF[] SIZES = {new SizeF(100, 40), new SizeF(100, 84)};
    private static final long HOUR = 3600000L;

    @Override int shows() { return MeshData.NODES | MeshData.STATUS; }
    @Override int title() { return R.string.w_status; }
    @Override int about() { return R.string.w_status_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.COLOR, Choice.BACK}; }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        boolean none = d.key.isEmpty();
        WidgetLook look = WidgetKit.look(c, id);
        int color = WidgetKit.colors(c, look)[0];
        int percent = d.batteryPercent();
        // wadamesh asks for the battery once per connection: it can be much older than the rest.
        boolean sameTime = percent >= 0 && Math.abs(d.lastData - d.batteryAt) < HOUR;
        String asOf = WidgetKit.asOf(c, d.lastData);
        String state = none ? c.getString(R.string.w_open) : MeshStore.linked() ? c.getString(R.string.w_connected, asOf) : asOf;
        String battery = percent < 0 ? "" : c.getString(R.string.w_battery, percent,
                String.format(Locale.getDefault(), "%.2f", d.millivolts / 1000.0));
        if (percent >= 0 && !sameTime) battery += " " + WidgetKit.asOf(c, d.batteryAt);
        int n = d.heardSince(d.knownAt(System.currentTimeMillis()) - 24 * HOUR);
        String heard = none ? "" : c.getResources().getQuantityString(R.plurals.w_heard, n, n);
        String power = battery;
        // One line in the smallest: a dot while connected, else when it was last heard.
        String small = (MeshStore.linked() ? c.getString(R.string.w_connected_short) : WidgetKit.time(c, d.lastData)) + (sameTime ? " \u00b7 " + percent + "%" : "");
        WidgetKit.push(m, id, WidgetKit.sized(m, id, SIZES, i -> {
            RemoteViews v = new RemoteViews(c.getPackageName(), i == 0 ? R.layout.w_status : R.layout.w_status_tall);
            WidgetKit.dress(v, look, color, R.id.name);
            v.setTextViewText(R.id.name, d.name.isEmpty() ? c.getString(R.string.w_status) : d.name);
            v.setTextViewText(R.id.state, i > 0 ? state : none ? c.getString(R.string.w_open_short) : small);
            if (i > 0) {
                v.setTextViewText(R.id.battery, power);
                v.setTextViewText(R.id.heard, heard);
            }
            v.setOnClickPendingIntent(android.R.id.background, d.key.isEmpty() ? WidgetKit.openApp(c, 2) : PageScreen.open(c, PageScreen.Page.STATUS, id));
            return v;
        }));
    }
}
