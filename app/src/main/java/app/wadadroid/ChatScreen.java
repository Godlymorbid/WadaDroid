// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** One chat. What is written here goes straight to the radio. */
public class ChatScreen extends Screen {
    private static final int PAGE = 100, FEW = 40;

    private static final class Line { Chats.Row row; String who; }   // null: the button for older ones

    private String chat = "";
    private List<Line> lines = new ArrayList<>();
    private int most = PAGE, room = 0;
    private boolean started;
    private EditText write;
    private ListView list;
    private final BaseAdapter rows = new BaseAdapter() {
        @Override public int getCount() { return lines.size(); }
        @Override public Object getItem(int i) { return lines.get(i); }
        @Override public long getItemId(int i) { return lines.get(i).row == null ? 0 : lines.get(i).row.id; }
        @Override public boolean hasStableIds() { return true; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return lines.get(i).row == null ? 1 : 0; }
        @Override public View getView(int i, View old, ViewGroup in) { return line(lines.get(i), old, in); }
    };

    static Intent intent(Context c, String chat) { return new Intent(c, ChatScreen.class).setData(Uri.fromParts("chat", chat, null)); }

    /** From a widget or a notification. The data makes it one of its own for each chat. */
    static PendingIntent open(Context c, String chat) {
        return PendingIntent.getActivity(c, 20, intent(c, chat).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private SharedPreferences drafts() { return getSharedPreferences("drafts", MODE_PRIVATE); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(R.layout.chat);
        write = findViewById(R.id.write);
        list = findViewById(R.id.list);
        list.setAdapter(rows);
        list.setEmptyView(findViewById(R.id.empty));
        list.setOnItemClickListener((l, v, i, id) -> tapped(lines.get(i)));
        list.setOnItemLongClickListener((l, v, i, id) -> { if (lines.get(i).row != null) menu(lines.get(i).row); return true; });
        findViewById(R.id.send).setOnClickListener(v -> send());
        write.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { count(); }
        });
        extra(R.drawable.s_delete, R.string.c_delete_chat, () -> new AlertDialog.Builder(this).setMessage(R.string.c_delete_sure).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.c_delete, (d, i) -> { MeshStore.get(this).deleteChat(chat); finish(); }).show());
        show(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        keepDraft();
        setIntent(i);
        show(i);
        if (isShown()) Alerts.open(this, chat);
        refresh();
    }

    private void show(Intent i) {
        chat = i.getData() == null ? "" : i.getData().getSchemeSpecificPart();
        most = PAGE;
        started = false;
        room = 0;
        lines = new ArrayList<>();
        rows.notifyDataSetChanged();
        write.setText(drafts().getString(chat, ""));
        write.setSelection(write.length());
    }

    /** From a notification there is no list of chats behind it. */
    @Override void back() { if (isTaskRoot()) startActivity(new Intent(this, ChatsScreen.class)); finish(); }

    private void keepDraft() {
        String s = write.getText().toString();
        if (s.trim().isEmpty()) drafts().edit().remove(chat).apply(); else drafts().edit().putString(chat, s).apply();
    }

    @Override protected void onStart() { super.onStart(); Alerts.open(this, chat); }
    @Override protected void onStop() { Alerts.open(this, ""); keepDraft(); super.onStop(); }

    @Override
    void refresh() {
        String of = chat;
        int want = most;
        sub(link());
        MeshStore m = MeshStore.get(this);
        m.work(() -> {
            MeshData d = m.latest();
            List<Line> got = new ArrayList<>();
            List<Chats.Row> all = m.chats().last(d.key, of, want);
            if (all.size() == want) got.add(new Line());
            MeshData.Node peer = d.peer(of);
            boolean group = of.startsWith("c:") || peer != null && peer.type == MeshData.ROOM;
            for (Chats.Row r : all) {
                Line l = new Line();
                l.row = r;
                l.who = r.mine || !group ? "" : !r.who.isEmpty() ? r.who : d.nameOf(r.peer);
                got.add(l);
            }
            m.chats().read(d.key, of);
            String name = d.chatName(of);
            int bytes = d.room(of);
            runOnUiThread(() -> { if (isShown() && of.equals(chat)) { title(name); room = bytes; count(); fill(got); } });
        });
    }

    private void fill(List<Line> got) {
        findViewById(R.id.empty);
        this.<TextView>findViewById(R.id.empty).setText(R.string.c_no_messages);
        if (same(got)) return;
        boolean end = !started || list.getLastVisiblePosition() >= lines.size() - 2, mine = !got.isEmpty() && got.get(got.size() - 1).row.mine
                && (lines.isEmpty() || got.get(got.size() - 1).row.id != lines.get(lines.size() - 1).row.id);
        // Otherwise what the user reads stays where it is.
        int at = list.getFirstVisiblePosition();
        View first = list.getChildAt(0);
        if (lines.size() > at && at >= 0 && lines.get(at).row == null && list.getChildCount() > 1) { at++; first = list.getChildAt(1); }
        long id = at < lines.size() && lines.get(at).row != null ? lines.get(at).row.id : -1;
        int top = first == null ? 0 : first.getTop() - list.getPaddingTop();
        lines = got;
        rows.notifyDataSetChanged();
        if (end || mine) list.setSelection(lines.size() - 1);
        else for (int i = 0; i < lines.size(); i++) if (lines.get(i).row != null && lines.get(i).row.id == id) { list.setSelectionFromTop(i, top); break; }
        started = true;
    }

    private boolean same(List<Line> got) {
        if (!started || got.size() != lines.size()) return false;
        for (int i = 0; i < got.size(); i++) {
            Line a = got.get(i), b = lines.get(i);
            if ((a.row == null) != (b.row == null) || a.row != null && (a.row.id != b.row.id || a.row.state != b.row.state || !a.who.equals(b.who))) return false;
        }
        return true;
    }

    private View line(Line l, View old, ViewGroup in) {
        if (l.row == null) {
            TextView t = old != null ? (TextView) old : Rows.heading(this);
            t.setText(R.string.c_older);
            return t;
        }
        View v = old != null ? old : getLayoutInflater().inflate(R.layout.bubble, in, false);
        Chats.Row r = l.row;
        LinearLayout b = v.findViewById(R.id.bubble);
        b.setBackgroundResource(r.mine ? R.drawable.s_mine : R.drawable.s_other);
        ((FrameLayout.LayoutParams) b.getLayoutParams()).gravity = r.mine ? Gravity.END : Gravity.START;
        b.requestLayout();
        int widest = Math.round(getResources().getDisplayMetrics().widthPixels * 0.8f);
        ChatsScreen.put(v, R.id.name, l.who);
        TextView text = v.findViewById(R.id.text);
        text.setMaxWidth(widest);
        text.setText(r.text);
        String state = !r.mine ? "" : getString(r.state == Chats.SENDING ? R.string.c_sending : r.state == Chats.DELIVERED ? R.string.c_delivered
                : r.state == Chats.FAILED ? R.string.c_not_sent_tap : R.string.c_sent);
        TextView time = v.findViewById(R.id.time);
        time.setText(state.isEmpty() ? WidgetKit.time(this, r.time()) : WidgetKit.time(this, r.time()) + " \u00b7 " + state);
        time.setTextColor(r.state == Chats.FAILED ? 0xFFFF9E80 : getColor(R.color.w_dim));
        return v;
    }

    private void tapped(Line l) {
        if (l.row == null) { most += 2 * PAGE; refresh(); }
        else if (l.row.state == Chats.FAILED) again(l.row);
    }

    private void again(Chats.Row r) {
        if (r.state == Chats.FAILED) MeshStore.get(this).deleteMessage(r.id);
        send(r.text);
    }

    private void menu(Chats.Row r) {
        List<String> names = new ArrayList<>();
        names.add(getString(R.string.c_copy));
        names.add(getString(R.string.c_delete));
        if (r.mine && r.state != Chats.SENDING) names.add(getString(R.string.c_again));
        new AlertDialog.Builder(this).setItems(names.toArray(new String[0]), (d, i) -> {
            if (i == 0) getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", r.text));
            else if (i == 1) MeshStore.get(this).deleteMessage(r.id);
            else again(r);
        }).show();
    }

    private int left() { return room - Frame.clean(write.getText().toString()).getBytes(StandardCharsets.UTF_8).length; }

    private void count() {
        boolean some = !write.getText().toString().trim().isEmpty();
        int left = left();
        View send = findViewById(R.id.send);
        send.setEnabled(some && (left >= 0 || room == 0));
        send.setAlpha(send.isEnabled() ? 1 : 0.4f);
        TextView t = findViewById(R.id.left);
        t.setVisibility(room > 0 && left < FEW ? View.VISIBLE : View.GONE);
        t.setText(String.valueOf(left));
        t.setContentDescription(getResources().getQuantityString(R.plurals.c_left, left, left));
        t.setTextColor(left < 0 ? 0xFFFF9E80 : getColor(R.color.w_dim));
    }

    private void send() {
        String s = write.getText().toString();
        if (s.trim().isEmpty()) return;
        write.setText("");
        keepDraft();
        send(s);
    }

    private void send(String s) {
        String to = chat;
        MeshStore.get(this).send(to, s, why -> {
            if (why == 0 || why == R.string.c_not_sent) return;   // the message itself says so
            runOnUiThread(() -> {   // it was not even tried: the words come back
                Toast.makeText(this, why, Toast.LENGTH_LONG).show();
                if (to.equals(chat) && write.length() == 0) { write.setText(s); write.setSelection(write.length()); }
            });
        });
    }
}