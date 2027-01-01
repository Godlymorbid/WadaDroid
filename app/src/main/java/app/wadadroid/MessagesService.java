// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

/** Gives the messages widget its rows on Android 8 to 11. */
public class MessagesService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent i) {
        Context c = getApplicationContext();
        int id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        return new RemoteViewsFactory() {
            private MeshData d = new MeshData();
            private boolean hide;
            @Override public void onCreate() { }
            @Override public void onDataSetChanged() { d = MeshStore.read(c); hide = MessagesWidget.hidesText(c, id); }
            @Override public void onDestroy() { }
            @Override public int getCount() { return MessagesWidget.count(d); }
            @Override public RemoteViews getViewAt(int p) {
                return p < getCount() ? MessagesWidget.row(c, d, MessagesWidget.message(d, p), hide) : null;
            }
            @Override public RemoteViews getLoadingView() { return null; }
            @Override public int getViewTypeCount() { return 1; }
            @Override public long getItemId(int p) { return p < getCount() ? MessagesWidget.rowId(MessagesWidget.message(d, p)) : p; }
            @Override public boolean hasStableIds() { return true; }
        };
    }
}
