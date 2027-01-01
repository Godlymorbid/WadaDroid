// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.widget.Toast;

/** "Add a widget" from inside the app. The setup screen is not shown this way: a tap on the weather, or on the time of the messages, opens it. */
final class WidgetPins {
    /** In the same order as {@link WidgetKit#KINDS}. */
    private static final int[] NAMES = {R.string.w_radar, R.string.w_weather, R.string.w_messages, R.string.w_status};

    private WidgetPins() { }

    static void show(Activity a) {
        AppWidgetManager m = AppWidgetManager.getInstance(a);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle(R.string.w_add).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.w_forget, (dialog, i) -> {
                    MeshStore.get(a).clear();
                    Toast.makeText(a, R.string.w_forgotten, Toast.LENGTH_SHORT).show();
                });
        if (m == null || !m.isRequestPinAppWidgetSupported()) { b.setMessage(R.string.w_add_how).show(); return; }
        String[] names = new String[NAMES.length];
        for (int i = 0; i < names.length; i++) names[i] = a.getString(NAMES[i]);
        b.setItems(names, (dialog, i) -> { if (!pin(a, m, WidgetKit.KINDS[i])) how(a); }).show();
    }

    private static boolean pin(Activity a, AppWidgetManager m, Class<?> kind) {
        MeshStore.get(a).flush();   // the new widget starts with what was saved last
        try { return m.requestPinAppWidget(new ComponentName(a, kind), null, null); }
        catch (IllegalStateException e) { return false; }   // the app is no longer in front
    }

    private static void how(Activity a) {
        if (!a.isFinishing()) new AlertDialog.Builder(a).setTitle(R.string.w_add).setMessage(R.string.w_add_how)
                .setPositiveButton(android.R.string.ok, null).show();
    }
}
