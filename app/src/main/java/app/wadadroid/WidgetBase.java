// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

/**
 * A widget is always drawn from what is saved, never from the network. The class names of the four
 * widgets must stay: an update that renames one takes it off everyone's home screen.
 */
abstract class WidgetBase extends AppWidgetProvider {
    abstract void draw(Context c, AppWidgetManager m, int id, MeshData d);

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        MeshData d = MeshStore.read(c);
        for (int id : ids) tryDraw(c, m, id, d);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle options) {
        tryDraw(c, m, id, MeshStore.read(c));
    }

    private void tryDraw(Context c, AppWidgetManager m, int id, MeshData d) {
        try { draw(c, m, id, d); } catch (RuntimeException e) { Log.w(WidgetKit.TAG, "draw", e); }
    }

    /** Draws only: it starts nothing. */
    static void drawAll(Context c, WidgetBase w, MeshData d) {
        for (int id : WidgetKit.ids(c, w.getClass())) w.tryDraw(c, AppWidgetManager.getInstance(c), id, d);
    }
}
