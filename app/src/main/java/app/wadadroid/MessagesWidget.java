// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.util.ArrayList;
import java.util.List;

/** The latest messages, newest first. */
public class MessagesWidget extends WidgetBase {
    static final int MAX = 20;

    static boolean hidesText(Context c, int id) { return WidgetKit.prefs(c).getBoolean("hide " + id, false); }

    static void hideText(Context c, int id, boolean hide) { WidgetKit.prefs(c).edit().putBoolean("hide " + id, hide).apply(); }

    @Override int shows() { return MeshData.MESSAGES; }
    @Override int title() { return R.string.w_messages; }
    @Override int about() { return R.string.w_messages_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.CHATS, Choice.COLOR, Choice.BACK}; }
    @Override Class<?> setup() { return MessagesSetup.class; }
    @Override String[] remembers() { return new String[]{"hide "}; }

    /** The ones it shows, newest first. */
    static List<MeshData.Message> all(MeshData d, WidgetLook look) {
        List<MeshData.Message> all = new ArrayList<>();
        for (int i = d.messages.size() - 1; i >= 0 && all.size() < MAX; i--) if (look.wants(d.messages.get(i))) all.add(d.messages.get(i));
        return all;
    }

    static long rowId(MeshData.Message x) { return (long) x.id().hashCode() << 32 ^ x.at; }

    static RemoteViews row(Context c, MeshData d, MeshData.Message x, boolean hide) {
        String who = !x.who.isEmpty() ? x.who : d.nameOf(x.peer);
        String where = x.channel >= 0 ? d.where(x) : x.room.isEmpty() ? "" : d.nameOf(x.room);
        String title = x.mine ? c.getString(R.string.w_you_to, where.isEmpty() ? who : where)
                : where.isEmpty() ? who : who.isEmpty() ? where : c.getString(R.string.w_in, who, where);
        RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.w_message_row);
        r.setTextViewText(R.id.from, title);
        r.setTextViewText(R.id.time, WidgetKit.time(c, MeshData.shownTime(x.at, x.sent)));
        r.setTextViewText(R.id.text, hide ? "" : x.text);
        r.setViewVisibility(R.id.text, hide ? View.GONE : View.VISIBLE);
        r.setOnClickFillInIntent(R.id.row, new Intent().setData(Uri.fromParts("chat", d.chatOf(x), null)));   // the list's own intent says the rest
        return r;
    }

    @Override
    @SuppressWarnings("deprecation")   // the ways of Android 8 to 11
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.w_messages);
        PendingIntent open = d.key.isEmpty() ? WidgetKit.openApp(c, 3) : ChatsScreen.open(c);
        WidgetLook look = WidgetKit.look(c, id);
        WidgetKit.dress(v, look, WidgetKit.colors(c, look)[0], R.id.name);
        v.setTextViewText(R.id.asof, WidgetKit.asOf(c, d.lastData));
        v.setTextViewText(R.id.empty, c.getString(d.key.isEmpty() ? R.string.w_open : R.string.w_no_messages));
        v.setOnClickPendingIntent(R.id.title, open);
        v.setOnClickPendingIntent(R.id.empty, open);
        // Added from inside the app its setup was not shown, and older home screens never offer it: the time opens it.
        v.setOnClickPendingIntent(R.id.asof, WidgetKit.openSetup(c, MessagesSetup.class, id));
        v.setEmptyView(R.id.list, R.id.empty);
        // The one that must be mutable: each row's own intent is merged into it. So it names its target.
        v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 4,
                new Intent(c, ChatScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)));
        if (Build.VERSION.SDK_INT >= 31) {
            boolean hide = hidesText(c, id);
            RemoteViews.RemoteCollectionItems.Builder b = new RemoteViews.RemoteCollectionItems.Builder()
                    .setHasStableIds(true).setViewTypeCount(1);
            for (MeshData.Message x : all(d, look)) b.addItem(rowId(x), row(c, d, x, hide));
            v.setRemoteAdapter(R.id.list, b.build());
            WidgetKit.push(m, id, v);
        } else {
            Intent s = new Intent(c, MessagesService.class).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            s.setData(Uri.parse(s.toUri(Intent.URI_INTENT_SCHEME)));   // or all widgets would share one list
            v.setRemoteAdapter(R.id.list, s);
            WidgetKit.push(m, id, v);
            m.notifyAppWidgetViewDataChanged(id, R.id.list);
        }
    }
}
