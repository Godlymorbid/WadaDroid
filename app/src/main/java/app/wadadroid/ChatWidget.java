// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import app.wadadroid.WidgetLook.Choice;

import java.util.ArrayList;
import java.util.List;

/** The latest messages of one channel, room or contact. */
public class ChatWidget extends WidgetBase {
    @Override int shows() { return MeshData.MESSAGES; }
    @Override int title() { return R.string.w_chat; }
    @Override int about() { return R.string.w_chat_about; }
    @Override Choice[] choices() { return new Choice[]{Choice.COLOR, Choice.BACK}; }
    @Override Class<?> setup() { return PickSetup.class; }
    @Override String[] remembers() { return new String[]{"chat ", "hide "}; }

    static String chat(Context c, int id) { return WidgetKit.prefs(c).getString("chat " + id, ""); }

    @Override
    void draw(Context c, AppWidgetManager m, int id, MeshData d) {
        String chat = chat(c, id);
        boolean hide = MessagesWidget.hidesText(c, id);
        List<MeshData.Message> all = new ArrayList<>();
        if (!chat.isEmpty())
            for (int i = d.messages.size() - 1; i >= 0; i--) if (d.chatOf(d.messages.get(i)).equals(chat)) all.add(d.messages.get(i));
        WidgetKit.push(m, id, ListLook.of(c, m, id, WidgetKit.look(c, id), chat.isEmpty() ? WidgetKit.openSetup(c, PickSetup.class, id) : ChatScreen.open(c, chat), WidgetKit.openSetup(c, PickSetup.class, id),
                chat.isEmpty() ? c.getString(title()) : d.chatName(chat), WidgetKit.asOf(c, d.lastData),
                c.getString(chat.isEmpty() ? R.string.w_pick_chat : R.string.w_no_messages), all.size(), 36, hide ? 24 : 54, (i, wide) -> {
                    MeshData.Message x = all.get(i);
                    RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.w_chat_row);
                    String who = x.mine ? c.getString(R.string.w_you) : !x.who.isEmpty() ? x.who : d.nameOf(x.peer);
                    r.setTextViewText(R.id.from, who);
                    r.setTextViewText(R.id.time, WidgetKit.time(c, MeshData.shownTime(x.at, x.sent)));
                    r.setTextViewText(R.id.text, hide ? "" : x.text);
                    r.setViewVisibility(R.id.text, hide ? View.GONE : View.VISIBLE);
                    return r;
                }));
    }
}
