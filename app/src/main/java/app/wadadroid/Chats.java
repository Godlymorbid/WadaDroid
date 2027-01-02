// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every message of every radio, for the app's own chats. {@link MeshData} keeps only the last ones, for the widgets.
 * Only on {@link MeshStore}'s thread.
 */
final class Chats extends SQLiteOpenHelper {
    static final int GOT = 0, SENDING = 1, SENT = 2, DELIVERED = 3, FAILED = 4;
    private static final int MOST = 50000;
    private static final long SAME_MS = 600000;

    static final class Row {
        long id, at, sent;
        boolean mine;
        String chat, peer, who, text;
        int state;
        long time() { return mine ? at : MeshData.shownTime(at, sent); }
    }

    private boolean made;   // just now: what the widgets kept belongs in it

    Chats(Context c) { super(c, "chats.db", null, 1); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, radio TEXT NOT NULL, chat TEXT NOT NULL, mine INTEGER NOT NULL, peer TEXT NOT NULL, "
                + "who TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL, sent INTEGER NOT NULL, state INTEGER NOT NULL, ack INTEGER NOT NULL DEFAULT 0, "
                + "UNIQUE (radio, chat, mine, peer, who, sent, text))");
        db.execSQL("CREATE INDEX by_time ON messages (radio, chat, at)");
        db.execSQL("CREATE TABLE seen (radio TEXT NOT NULL, chat TEXT NOT NULL, id INTEGER NOT NULL, PRIMARY KEY (radio, chat))");
        made = true;
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) { }

    /** Opens it. True the very first time. */
    boolean begin() {
        ContentValues v = new ContentValues();
        v.put("state", FAILED);
        getWritableDatabase().update("messages", v, "state=" + SENDING, null);   // the app ended in the middle of it
        return made;
    }

    /** False if it was there already; then a message that was on its way has arrived at the radio. */
    boolean add(String radio, String chat, MeshData.Message m, int state, long ack) {
        ContentValues v = new ContentValues();
        v.put("radio", radio);
        v.put("chat", chat);
        v.put("mine", m.mine ? 1 : 0);
        v.put("peer", m.room.isEmpty() && !m.mine ? "" : m.peer);   // who wrote it, if that is not the chat itself
        v.put("who", m.who);
        v.put("text", m.text);
        v.put("at", m.at);
        v.put("sent", m.sent);
        v.put("state", state);
        v.put("ack", ack);
        if (getWritableDatabase().insertWithOnConflict("messages", null, v, SQLiteDatabase.CONFLICT_IGNORE) >= 0) return true;
        if (state == SENT) set(radio, m, SENT, ack);
        return false;
    }

    /** What became of a message of ours. One that the radio took stays taken. */
    void set(String radio, MeshData.Message m, int state, long ack) {
        ContentValues v = new ContentValues();
        v.put("state", state);
        if (ack != 0) v.put("ack", ack);
        getWritableDatabase().update("messages", v, "radio=? AND mine=1 AND sent=? AND text=? AND state IN (" + SENDING + "," + FAILED + ")",
                new String[]{radio, String.valueOf(m.sent), m.text});
    }

    boolean delivered(String radio, long ack) {
        ContentValues v = new ContentValues();
        v.put("state", DELIVERED);
        return getWritableDatabase().update("messages", v, "id=(SELECT MAX(id) FROM messages WHERE radio=? AND ack=? AND state=" + SENT + ")",
                new String[]{radio, String.valueOf(ack)}) > 0;
    }

    /** From wadamesh's own files: only what is older than all that is here. */
    void addOld(String radio, String chat, OldChats.One o, long before) {
        if (o.at >= before) return;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM messages WHERE radio=? AND chat=? AND mine=? AND text=? AND ABS(at-?)<" + SAME_MS + " LIMIT 1",
                new String[]{radio, chat, o.mine ? "1" : "0", o.text, String.valueOf(o.at)})) { if (c.moveToFirst()) return; }
        MeshData.Message m = new MeshData.Message();
        m.mine = o.mine;
        m.who = o.channel ? o.who : "";
        m.text = o.text;
        m.at = m.sent = o.at;
        if (!o.channel && !o.mine && !o.who.isEmpty() && !o.who.equals(o.chat)) m.who = o.who;   // in a room
        if (o.mine && chat.startsWith("p:")) m.peer = chat.substring(2);
        add(radio, chat, m, o.mine ? SENT : GOT, 0);
    }

    /** When the first one came, or the end of time. */
    long oldest(String radio) { return number("SELECT MIN(at) FROM messages WHERE radio=?", Long.MAX_VALUE, radio); }
    /** So that no two of ours have the same time: radios take the second for a copy. */
    long lastSent(String radio) { return number("SELECT MAX(sent) FROM messages WHERE mine=1 AND radio=?", 0, radio); }

    private long number(String sql, long none, String... args) {
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) { return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : none; }
    }

    private static Row row(Cursor c) {
        Row r = new Row();
        r.id = c.getLong(0);
        r.chat = c.getString(1);
        r.mine = c.getInt(2) != 0;
        r.peer = c.getString(3);
        r.who = c.getString(4);
        r.text = c.getString(5);
        r.at = c.getLong(6);
        r.sent = c.getLong(7);
        r.state = c.getInt(8);
        return r;
    }
    private static final String ROW = "id, chat, mine, peer, who, text, at, sent, state";

    /** null: no longer there. */
    Row get(long id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ROW + " FROM messages WHERE id=?", new String[]{String.valueOf(id)})) { return c.moveToFirst() ? row(c) : null; }
    }

    /** The newest ones, oldest of them first. */
    List<Row> last(String radio, String chat, int most) {
        List<Row> all = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ROW + " FROM messages WHERE radio=? AND chat=? ORDER BY at DESC, id DESC LIMIT " + most, new String[]{radio, chat})) {
            while (c.moveToNext()) all.add(row(c));
        }
        Collections.reverse(all);
        return all;
    }

    /** The newest one of each chat, newest first. */
    List<Row> chats(String radio) {
        List<Row> all = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + ROW + ", MAX(at) FROM messages WHERE radio=? GROUP BY chat ORDER BY at DESC", new String[]{radio})) {
            while (c.moveToNext()) all.add(row(c));
        }
        return all;
    }

    Map<String, Integer> unread(String radio) {
        Map<String, Integer> all = new HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT m.chat, COUNT(*) FROM messages m LEFT JOIN seen s ON s.radio=m.radio AND s.chat=m.chat "
                + "WHERE m.radio=? AND m.mine=0 AND m.id>IFNULL(s.id,0) GROUP BY m.chat", new String[]{radio})) {
            while (c.moveToNext()) all.put(c.getString(0), c.getInt(1));
        }
        return all;
    }

    /** True if something was unread. */
    boolean read(String radio, String chat) {
        if (!unread(radio).containsKey(chat)) return false;
        getWritableDatabase().execSQL("INSERT OR REPLACE INTO seen SELECT radio, chat, MAX(id) FROM messages WHERE radio=? AND chat=? GROUP BY radio, chat", new Object[]{radio, chat});
        return true;
    }

    void readAll(String radio) {
        getWritableDatabase().execSQL("INSERT OR REPLACE INTO seen SELECT radio, chat, MAX(id) FROM messages WHERE radio=? GROUP BY radio, chat", new Object[]{radio});
    }

    void drop(String radio, String chat) { getWritableDatabase().delete("messages", "radio=? AND chat=?", new String[]{radio, chat}); }
    void drop(long id) { getWritableDatabase().delete("messages", "id=?", new String[]{String.valueOf(id)}); }

    /** Never in a user's way: many years of a busy channel. */
    void tidy() { getWritableDatabase().execSQL("DELETE FROM messages WHERE id<=(SELECT MAX(id) FROM messages)-" + MOST); }

    /** All of it or nothing, and much faster. */
    void together(Runnable r) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try { r.run(); db.setTransactionSuccessful(); } finally { db.endTransaction(); }
    }
}