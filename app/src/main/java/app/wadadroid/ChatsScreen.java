// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** All chats, the newest first, then everybody else the radio knows. */
public class ChatsScreen extends Screen {
    private static final int MANY = 12;

    private static final class Entry {
        String chat;              // null: a heading
        String name = "", text = "", time = "";
        int icon, unread;
    }

    private List<Entry> all = new ArrayList<>(), shown = new ArrayList<>();
    private boolean none;         // there was no radio yet
    private final BaseAdapter rows = new BaseAdapter() {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return shown.get(i).chat == null ? 1 : 0; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return shown.get(i).chat != null; }

        @Override
        public View getView(int i, View old, ViewGroup in) {
            Entry e = shown.get(i);
            if (e.chat == null) {
                TextView t = old != null ? (TextView) old : Rows.heading(ChatsScreen.this);
                t.setText(e.name);
                return t;
            }
            View v = old != null ? old : getLayoutInflater().inflate(R.layout.chat_row, in, false);
            v.<ImageView>findViewById(R.id.icon).setImageResource(e.icon);
            put(v, R.id.name, e.name);
            put(v, R.id.text, e.text);
            put(v, R.id.time, e.time);
            put(v, R.id.unread, e.unread == 0 ? "" : String.valueOf(e.unread));
            return v;
        }
    };

    static void put(View v, int id, String s) {
        TextView t = v.findViewById(id);
        t.setText(s);
        t.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    static PendingIntent open(Context c) {
        return PendingIntent.getActivity(c, 22, new Intent(c, ChatsScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(R.layout.chats);
        title(getString(R.string.c_chats));
        ListView list = findViewById(R.id.list);
        list.setAdapter(rows);
        list.setEmptyView(findViewById(R.id.empty));
        list.setOnItemClickListener((l, v, i, id) -> startActivity(ChatScreen.intent(this, shown.get(i).chat)));
        this.<EditText>findViewById(R.id.find).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
    }

    @Override
    void refresh() {
        sub(link());
        MeshStore m = MeshStore.get(this);
        m.work(() -> {
            MeshData d = m.latest();
            List<Entry> got = new ArrayList<>();
            Set<String> there = new HashSet<>();
            Map<String, Integer> unread = m.chats().unread(d.key);
            for (Chats.Row r : m.chats().chats(d.key)) {
                Entry e = entry(d, r.chat);
                String who = r.mine ? getString(R.string.w_you) : !r.who.isEmpty() ? r.who : d.nameOf(r.peer);
                e.text = (who.isEmpty() ? "" : who + ": ") + r.text.replace('\n', ' ');
                e.time = WidgetKit.shortTime(this, r.time());
                e.unread = unread.getOrDefault(r.chat, 0);
                there.add(r.chat);
                got.add(e);
            }
            List<Entry> more = new ArrayList<>();
            for (String s : d.chats()) if (!there.contains(s)) more.add(entry(d, s));
            if (!more.isEmpty() && !got.isEmpty()) {
                Entry head = new Entry();
                head.name = getString(R.string.c_start);
                got.add(head);
            }
            got.addAll(more);
            runOnUiThread(() -> { if (isShown()) { none = d.key.isEmpty(); all = got; filter(); } });
        });
    }

    private static Entry entry(MeshData d, String chat) {
        Entry e = new Entry();
        e.chat = chat;
        e.name = d.chatName(chat);
        MeshData.Node n = d.peer(chat);
        e.icon = chat.startsWith("c:") ? R.drawable.s_channel : ListLook.icon(n == null ? MeshData.CHAT : n.type);
        return e;
    }

    private void filter() {
        EditText find = findViewById(R.id.find);
        find.setVisibility(all.size() > MANY || find.length() > 0 ? View.VISIBLE : View.GONE);
        String s = find.getText().toString().trim().toLowerCase(Locale.getDefault());
        if (s.isEmpty()) shown = all;
        else {
            shown = new ArrayList<>();
            for (Entry e : all) if (e.chat != null && e.name.toLowerCase(Locale.getDefault()).contains(s)) shown.add(e);
        }
        this.<TextView>findViewById(R.id.empty).setText(s.isEmpty() || none ? R.string.c_none : R.string.c_none_found);
        rows.notifyDataSetChanged();
    }
}