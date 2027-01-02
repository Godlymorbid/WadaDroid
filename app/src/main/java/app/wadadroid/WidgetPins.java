// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** "Add a widget" from inside the app. */
final class WidgetPins {
    private static final long SOON = 120000;
    private static Intent setup;      // of a widget that was just added
    private static long setupAt;

    private WidgetPins() { }

    /** The app is in front again, and the home screen's own dialog is gone. */
    static void front(Activity a) {
        Intent i = setup;
        setup = null;
        if (i != null && SystemClock.elapsedRealtime() - setupAt < SOON) a.startActivity(i);
    }

    static void show(Activity a) {
        AppWidgetManager m = AppWidgetManager.getInstance(a);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle(R.string.w_add).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.w_forget, (dialog, i) -> {
                    MeshStore.get(a).clear();
                    Toast.makeText(a, R.string.w_forgotten, Toast.LENGTH_SHORT).show();
                });
        boolean some = WidgetKit.any(a), adds = m != null && m.isRequestPinAppWidgetSupported();
        if (!some && !adds) { b.setMessage(R.string.w_add_how).show(); return; }
        // First the ones that are there. A third button would leave no room for the others.
        List<WidgetBase> all = new ArrayList<>();
        if (some) all.add(null);
        if (adds) all.addAll(Arrays.asList(WidgetKit.ALL));
        b.setAdapter(new ArrayAdapter<String>(a, android.R.layout.simple_list_item_2, android.R.id.text1, new String[all.size()]) {
            @Override public String getItem(int i) { return ""; }

            @Override
            public View getView(int i, View old, ViewGroup in) {
                View v = super.getView(i, old, in);
                v.<TextView>findViewById(android.R.id.text1).setText(all.get(i) == null ? R.string.w_change : all.get(i).title());
                v.<TextView>findViewById(android.R.id.text2).setText(all.get(i) == null ? R.string.w_change_about : all.get(i).about());
                return v;
            }
        }, (dialog, i) -> { if (all.get(i) == null) change(a); else if (!pin(a, m, all.get(i).getClass())) how(a); }).show();
    }

    /** The widgets on the home screen: not every home screen offers their settings. */
    private static void change(Activity a) {
        List<WidgetBase> kinds = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (WidgetBase w : WidgetKit.ALL) {
            int[] all = WidgetKit.ids(a, w.getClass());
            for (int i = 0; i < all.length; i++) {
                kinds.add(w);
                ids.add(all[i]);
                String of = w instanceof NodeWidget ? WidgetKit.prefs(a).getString("node name " + all[i], "")
                        : w instanceof ChatWidget ? ChatWidget.chat(a, all[i]).startsWith("c:") ? ChatWidget.chat(a, all[i]).substring(2) : "" : "";
                names.add(a.getString(w.title()) + (!of.isEmpty() ? ": " + of : all.length > 1 ? " " + (i + 1) : ""));
            }
        }
        new AlertDialog.Builder(a).setTitle(R.string.w_change).setNegativeButton(android.R.string.cancel, null)
                .setItems(names.toArray(new String[0]), (dialog, i) -> a.startActivity(WidgetKit.setup(a, kinds.get(i).setup(), ids.get(i)))).show();
    }

    private static boolean pin(Activity a, AppWidgetManager m, Class<?> kind) {
        MeshStore.get(a).flush();   // the new widget starts with what was saved last
        // Mutable: Android adds the number of the new widget.
        PendingIntent done = PendingIntent.getBroadcast(a, 0, new Intent(a, Done.class),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        try { return m.requestPinAppWidget(new ComponentName(a, kind), null, done); }
        catch (IllegalStateException e) { return false; }   // the app is no longer in front
    }

    private static void how(Activity a) {
        if (!a.isFinishing()) new AlertDialog.Builder(a).setTitle(R.string.w_add).setMessage(R.string.w_add_how)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    /** The home screen took it. This way it shows no setup screen, so the app does. */
    public static class Done extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            int id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            for (WidgetBase w : WidgetKit.ALL)
                for (int x : WidgetKit.ids(c, w.getClass())) {
                    if (x != id) continue;
                    Toast.makeText(c, c.getString(R.string.w_added, c.getString(w.title())), Toast.LENGTH_SHORT).show();
                    if (!w.asks()) continue;
                    setup = WidgetKit.setup(c, w.setup(), id);
                    setupAt = SystemClock.elapsedRealtime();
                    Activity screen = Radio.get(c).screen;
                    if (screen != null && screen.hasWindowFocus()) front(screen);
                }
        }
    }
}
