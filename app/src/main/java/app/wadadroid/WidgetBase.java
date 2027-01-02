// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

/**
 * A widget is always drawn from what is saved, never from the network. The class names of the widgets
 * must stay: an update that renames one takes it off everyone's home screen.
 */
abstract class WidgetBase extends AppWidgetProvider {
    abstract void draw(Context c, AppWidgetManager m, int id, MeshData d);

    /** After which changes of {@link MeshData} it is drawn again. */
    abstract int shows();
    abstract int title();
    abstract int about();

    /** What can be chosen for it, in this order. */
    abstract WidgetLook.Choice[] choices();

    /** Its setup screen. */
    Class<?> setup() { return WidgetSetup.class; }

    /** It shows nothing useful before something was chosen. */
    boolean asks() { return setup() != WidgetSetup.class; }

    /** Is it to be drawn again after these changes? */
    boolean wants(Context c, int what) { return (what & shows()) != 0; }

    /** What is remembered for one widget, as the start of a name in {@link WidgetKit#prefs}. */
    String[] remembers() { return new String[0]; }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        WidgetKit.counted();
        Radio.tick();
        later(c, m, ids);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle options) { later(c, m, id); }

    /** Reading and drawing take a moment: not on the main thread, which also shows the app. */
    private void later(Context c, AppWidgetManager m, int... ids) {
        PendingResult r = goAsync();   // Android keeps the app awake until finish()
        MeshStore.get(c).work(() -> {
            try {
                MeshData d = MeshStore.get(c).latest();
                for (int id : ids) tryDraw(c, m, id, d);
            } finally { if (r != null) r.finish(); }
        });
    }

    /** The first one of its kind arrived, or the last one left: that decides whether the radio is kept. */
    @Override
    public void onEnabled(Context c) { WidgetKit.counted(); Radio.get(c).hold(); }

    @Override
    public void onDisabled(Context c) { WidgetKit.counted(); Radio.get(c).hold(); }

    @Override
    public void onDeleted(Context c, int[] ids) {
        SharedPreferences.Editor e = WidgetKit.prefs(c).edit();
        for (int id : ids) {
            for (String s : remembers()) e.remove(s + id);
            for (WidgetLook.Choice x : WidgetLook.Choice.values()) e.remove(x.key(id));
        }
        e.apply();
    }

    private void tryDraw(Context c, AppWidgetManager m, int id, MeshData d) {
        try { draw(c, m, id, d); } catch (RuntimeException e) { Log.w(WidgetKit.TAG, "draw " + getClass().getSimpleName(), e); }
    }

    /** Draws only: it starts nothing. */
    static void drawAll(Context c, WidgetBase w, MeshData d) {
        int[] ids = WidgetKit.ids(c, w.getClass());
        for (int id : ids) w.tryDraw(c, AppWidgetManager.getInstance(c), id, d);
    }
}
